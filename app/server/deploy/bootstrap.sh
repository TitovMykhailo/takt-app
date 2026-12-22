#!/bin/bash
# First setup of a Takt server on Ubuntu/Debian. Run once as root (Azure portal → Run command → RunShellScript):
#   curl -fsSL https://raw.githubusercontent.com/TitovMykhailo/takt-app/<commit>/app/server/deploy/bootstrap.sh | bash -s -- <commit> [domain]
# Safe to run again: secrets, data and backups that exist are kept; nothing is opened but 22, 80 and 443.
set -euo pipefail
REF="${1:?usage: bootstrap.sh <40-char commit> [domain]}"
DOMAIN="${2:-takt-api.austriaeast.cloudapp.azure.com}"
REPO_URL="https://github.com/TitovMykhailo/takt-app.git"
LOG=/var/log/takt-bootstrap.log
exec 3>&1
exec > >(tee -a "$LOG") 2>&1
[[ "$REF" =~ ^[0-9a-f]{40}$ ]] || { echo "need a full commit id"; exit 2; }
[ "$(id -u)" = 0 ] || { echo "run as root"; exit 2; }
export DEBIAN_FRONTEND=noninteractive
say() { echo; echo "=== $*"; }

say "server"
. /etc/os-release; echo "$PRETTY_NAME | $(uname -srm)"
echo "cpu: $(nproc) x $(lscpu | awk -F: '/Model name/{gsub(/^ +/,"",$2);print $2; exit}')"
free -h | awk 'NR==2{print "ram: "$2" total, "$7" available"}'
df -h / | awk 'NR==2{print "disk /: "$2" total, "$4" free"}'
echo "listening before: $(ss -tlnH | awk '{print $4}' | sort -u | paste -sd' ')"

say "packages"
apt-get update -qq
apt-get install -y -qq python3 python3-venv git sqlite3 curl openssl ufw fail2ban unattended-upgrades \
  debian-keyring debian-archive-keyring apt-transport-https gnupg sudo >/dev/null
if ! command -v caddy >/dev/null; then
  curl -fsSL https://dl.cloudsmith.io/public/caddy/stable/gpg.key | gpg --dearmor --yes -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
  curl -fsSL https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt > /etc/apt/sources.list.d/caddy-stable.list
  apt-get update -qq && apt-get install -y -qq caddy >/dev/null
fi
echo "python $(python3 -V 2>&1 | cut -d' ' -f2), caddy $(caddy version | cut -d' ' -f1), sqlite $(sqlite3 -version | cut -d' ' -f1)"

say "system limits"
# Logs may not fill the disk; a small swap keeps a memory spike from killing the server.
mkdir -p /etc/systemd/journald.conf.d
printf '[Journal]\nSystemMaxUse=200M\nMaxRetentionSec=14day\n' > /etc/systemd/journald.conf.d/takt.conf
systemctl restart systemd-journald
if ! swapon --show | grep -q .; then
  fallocate -l 1G /swapfile && chmod 600 /swapfile && mkswap -q /swapfile && swapon /swapfile
  grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
# Security updates install themselves.
printf 'APT::Periodic::Update-Package-Lists "1";\nAPT::Periodic::Unattended-Upgrade "1";\n' > /etc/apt/apt.conf.d/20auto-upgrades

say "user, folders, secrets"
id takt >/dev/null 2>&1 || useradd --system --home /var/lib/takt --shell /usr/sbin/nologin takt
install -d -o takt -g takt -m 750 /var/lib/takt
install -d -o root -g root -m 711 /var/backups/takt
install -d -o root -g takt -m 750 /etc/takt
install -d -m 755 /opt/takt/releases /usr/local/lib/takt
NEW_ADMIN=""
if [ ! -f /etc/takt/takt.env ]; then
  NEW_ADMIN=$(openssl rand -hex 24)
  umask 027
  cat > /etc/takt/takt.env <<ENV
TAKT_DATA_DIR=/var/lib/takt
TAKT_BACKUP_DIR=/var/backups/takt
TAKT_AI_CONFIG=/var/lib/takt/ai.json
TAKT_HOST=127.0.0.1
TAKT_PORT=8080
TAKT_SECRET=$(openssl rand -hex 32)
TAKT_ADMIN_TOKEN=$NEW_ADMIN
ENV
  umask 022
  chown root:takt /etc/takt/takt.env && chmod 640 /etc/takt/takt.env
fi
if [ ! -f /etc/takt/backup.key ]; then
  (umask 077; openssl rand -base64 48 > /etc/takt/backup.key)
fi
[ -f /var/lib/takt/ai.json ] || { echo '{"provider":"none"}' > /var/lib/takt/ai.json; chown takt:takt /var/lib/takt/ai.json; }

say "code at $REF"
if [ ! -d /opt/takt/repo/.git ]; then git clone --quiet --no-checkout --filter=blob:none "$REPO_URL" /opt/takt/repo; fi
git -C /opt/takt/repo fetch --quiet origin "$REF" || git -C /opt/takt/repo fetch --quiet origin
tmp=$(mktemp -d); git -C /opt/takt/repo archive "$REF" app/server/deploy | tar -x -C "$tmp"
install -m 755 "$tmp"/app/server/deploy/*.sh /usr/local/lib/takt/
for u in takt.service takt-backup.service takt-backup.timer takt-deploy.service takt-deploy.timer; do
  install -m 644 "$tmp/app/server/deploy/$u" /etc/systemd/system/
done
sed "s/{\$TAKT_DOMAIN}/$DOMAIN/" "$tmp/app/server/deploy/Caddyfile" > /etc/caddy/Caddyfile
echo "$DOMAIN" > /etc/takt/domain
rm -rf "$tmp"
systemctl daemon-reload
systemctl enable -q takt
/usr/local/lib/takt/update.sh "$REF"

say "firewall and ssh"
ufw --force default deny incoming >/dev/null; ufw --force default allow outgoing >/dev/null
ufw allow 22/tcp >/dev/null; ufw allow 80/tcp >/dev/null; ufw allow 443/tcp >/dev/null
ufw --force enable >/dev/null
# No root over SSH, fewer tries. Passwords stay allowed until a key is set up and tested (see SECURITY.md).
printf 'PermitRootLogin no\nMaxAuthTries 4\nLoginGraceTime 30\nX11Forwarding no\n' > /etc/ssh/sshd_config.d/10-takt.conf
sshd -t && (systemctl reload ssh 2>/dev/null || systemctl reload sshd)
printf '[sshd]\nenabled = true\nmaxretry = 5\nbantime = 1h\nfindtime = 10m\n' > /etc/fail2ban/jail.d/takt.local
systemctl enable -q --now fail2ban && systemctl restart fail2ban

say "https"
systemctl enable -q caddy && systemctl restart caddy
systemctl enable -q --now takt-backup.timer takt-deploy.timer
ok=""
for _ in $(seq 1 40); do
  if curl -fsS -m 5 "https://$DOMAIN/health" >/dev/null 2>&1; then ok=1; break; fi
  sleep 3
done
[ -n "$ok" ] && echo "https://$DOMAIN/health answers with a trusted certificate" || echo "HTTPS not ready yet: is port 443 and 80 open in the Azure network security group? (journalctl -u caddy)"

say "backup and restore check"
/usr/local/lib/takt/backup.sh && /usr/local/lib/takt/restore-test.sh || true

say "summary"
/usr/local/lib/takt/health.sh
echo
echo "SSH host key fingerprints (compare when you first connect):"
for k in /etc/ssh/ssh_host_*_key.pub; do ssh-keygen -lf "$k"; done
if [ -n "$NEW_ADMIN" ]; then
  echo
  echo "ADMIN TOKEN (shown once; save it in a password manager, then give it to Claude only through the secure credential card):"
  echo "$NEW_ADMIN" >&3   # to the screen only, not into the log file
fi
echo "BACKUP KEY: /etc/takt/backup.key — copy it to a safe place; backups cannot be opened without it."
echo "done"
