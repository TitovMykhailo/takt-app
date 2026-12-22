#!/bin/bash
# Installs the Codex CLI on the TAKT VM as an isolated second developer. Run once as root
# (Azure portal › VM › Run command › RunShellScript); running it again is safe.
#
# What it does, and does not do:
# - a separate unprivileged user `codex`, no sudo, home on its own size-limited disk (/srv/codex);
# - Codex runs only inside a systemd sandbox: production data, backups, secrets, SSH keys, Caddy,
#   the local TAKT API (127.0.0.1, which trusts local callers) and the Azure metadata service are out of reach;
# - CPU, memory and process limits in codex.slice, so TAKT Cloud keeps its share;
# - Codex signs in with the owner's ChatGPT account (device code); no OpenAI API key, nothing paid per token;
# - tasks come from the git branch agents/queue of the private repo and results go back as codex/<id> branches.
#   The runner pushes nothing else; the SSH deploy key is readable by root only, never by Codex.
set -euo pipefail
CODEX_VERSION=0.179.0
NODE_MAJOR=22
SRC_DIR=$(cd "$(dirname "$0")" && pwd)
say() { printf '\n== %s\n' "$*"; }
[ "$(id -u)" = 0 ] || { echo "run as root"; exit 1; }

say "System"
. /etc/os-release; echo "OS: $PRETTY_NAME, kernel $(uname -r), arch $(uname -m)"
echo "CPU: $(nproc), memory: $(free -m | awk '/Mem:/{print $2" MB total, "$7" MB available"}')"
df -h / | tail -1
[ "$(uname -m)" = x86_64 ] || { echo "only x86_64 is prepared"; exit 1; }
avail_gb=$(df -BG --output=avail / | tail -1 | tr -dc 0-9)
mem_mb=$(free -m | awk '/Mem:/{print $2}')
[ "$avail_gb" -ge 8 ] || { echo "less than 8 GB free on /: not installing"; exit 1; }
[ "$mem_mb" -ge 3000 ] || { echo "less than 3 GB of memory: not installing"; exit 1; }
health_before=$(curl -fsS -m 5 http://127.0.0.1:8080/ready && echo ok || echo down)
echo "TAKT before: $health_before"

say "Packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq git python3-venv python3-pip jq xz-utils bubblewrap ca-certificates curl openssh-client >/dev/null
echo "git $(git --version | cut -d' ' -f3), python $(python3 --version | cut -d' ' -f2)"

say "Node.js $NODE_MAJOR (official tarball, checksum verified)"
if ! grep -q "^v$NODE_MAJOR\." <<<"$(/opt/node/bin/node --version 2>/dev/null)"; then
  tmp=$(mktemp -d)
  curl -fsSL "https://nodejs.org/dist/latest-v$NODE_MAJOR.x/SHASUMS256.txt" -o "$tmp/SHASUMS256.txt"
  tarball=$(awk '/linux-x64\.tar\.xz$/{print $2}' "$tmp/SHASUMS256.txt")
  curl -fsSL "https://nodejs.org/dist/latest-v$NODE_MAJOR.x/$tarball" -o "$tmp/$tarball"
  (cd "$tmp" && grep " $tarball\$" SHASUMS256.txt | sha256sum -c -)
  mkdir -p /opt && tar -xJf "$tmp/$tarball" -C /opt
  ln -sfn "/opt/${tarball%.tar.xz}" /opt/node
  rm -rf "$tmp"
fi
echo "node $(/opt/node/bin/node --version)"

say "Codex CLI $CODEX_VERSION (npm, integrity checked by npm)"
if ! grep -q "$CODEX_VERSION" <<<"$(/opt/codex/bin/codex --version 2>/dev/null)"; then
  PATH=/opt/node/bin:$PATH npm install -g --prefix /opt/codex --no-fund --no-audit "@openai/codex@$CODEX_VERSION" >/dev/null
fi
ln -sfn /opt/codex/bin/codex /usr/local/bin/codex
cat > /usr/local/bin/codex-env <<'EOF'
#!/bin/sh
# Codex as the codex user would see it (for manual checks by root): codex-env codex login status
exec env -i HOME=/srv/codex CODEX_HOME=/srv/codex/.codex PATH=/opt/node/bin:/opt/codex/bin:/usr/local/bin:/usr/bin:/bin "$@"
EOF
chmod 755 /usr/local/bin/codex-env
/opt/codex/bin/codex --version

say "User codex and its own disk"
id codex >/dev/null 2>&1 || useradd --system --user-group --home-dir /srv/codex --no-create-home --shell /bin/bash codex
gpasswd -d codex sudo >/dev/null 2>&1 || true
gpasswd -d codex adm >/dev/null 2>&1 || true
IMG=/var/lib/codex-disk.img
if [ ! -f "$IMG" ]; then
  size=6; [ "$avail_gb" -ge 20 ] && size=8
  fallocate -l "${size}G" "$IMG"; chmod 600 "$IMG"; mkfs.ext4 -q -L codex "$IMG"
fi
mkdir -p /srv/codex
grep -q "^$IMG " /etc/fstab || echo "$IMG /srv/codex ext4 loop,nosuid,nodev,noatime 0 2" >> /etc/fstab
mountpoint -q /srv/codex || mount /srv/codex
chown codex:codex /srv/codex; chmod 750 /srv/codex
for d in .codex inbox out wt; do install -d -o codex -g codex -m 750 "/srv/codex/$d"; done
sudo -u codex git config --global safe.directory /var/lib/codex-runner/takt.git
sudo -u codex git config --global user.name "Codex (TAKT VM)"
sudo -u codex git config --global user.email "codex@takt.invalid"
df -h /srv/codex | tail -1

say "Production data closed to everyone else (others: no access)"
for p in /var/lib/takt /etc/takt /var/backups/takt; do [ -e "$p" ] && chmod o-rwx "$p" && ls -ld "$p"; done
for h in /home/*; do [ -d "$h" ] && chmod o-rwx "$h"; done

say "Limits (codex.slice) and the runner"
install -d -m 755 /usr/local/lib/codex-runner
install -m 755 "$SRC_DIR/codex-runner.sh" "$SRC_DIR/codex-task.sh" /usr/local/lib/codex-runner/
install -m 644 "$SRC_DIR/codex.slice" "$SRC_DIR/codex-runner.service" "$SRC_DIR/codex-runner.timer" /etc/systemd/system/
install -d -m 700 /etc/codex-runner
install -d -m 755 /var/lib/codex-runner
install -d -m 700 /var/lib/codex-runner/state
[ -f /etc/codex-runner/runner.env ] || install -m 600 "$SRC_DIR/runner.env.example" /etc/codex-runner/runner.env
systemctl daemon-reload

say "GitHub access: a deploy key for the private repo (root only)"
# GitHub's published ed25519 host key, fingerprint SHA256:+DiY3wvvV6TuJJhbpZisF/zLDA0zPMSvHdkr4UvCOqU
echo "github.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl" > /etc/codex-runner/known_hosts
[ -f /etc/codex-runner/deploy_key ] || ssh-keygen -q -t ed25519 -N "" -C "takt-vm-codex-runner" -f /etc/codex-runner/deploy_key
chmod 600 /etc/codex-runner/deploy_key

say "Codex sign-in (ChatGPT account, device code)"
if grep -qi chatgpt <<<"$(codex-env runuser -u codex -- /opt/codex/bin/codex login status 2>&1)"; then
  echo "already signed in with ChatGPT"
else
  systemctl stop codex-login 2>/dev/null || true; systemctl reset-failed codex-login 2>/dev/null || true
  systemd-run --unit=codex-login --uid=codex --gid=codex -p Slice=codex.slice -p RuntimeMaxSec=1200 \
    -E HOME=/srv/codex -E CODEX_HOME=/srv/codex/.codex -E NO_COLOR=1 /opt/codex/bin/codex login --device-auth >/dev/null
  sleep 10
  journalctl -u codex-login --no-pager -o cat | tail -15
  echo "(the code above is valid for about 15 minutes; this script does not wait)"
fi

health_after=$(curl -fsS -m 5 http://127.0.0.1:8080/ready && echo ok || echo down)
say "TAKT after: $health_after"
cat <<EOF

NEXT STEPS FOR THE OWNER
1) Sign Codex in: open the link above on your phone or computer, sign in to ChatGPT, enter the code.
   (If ChatGPT says device codes are off: ChatGPT › Settings › Security › allow device code sign-in for Codex,
    then run this script again for a fresh code.)
2) GitHub › titovmykhailo/takt › Settings › Deploy keys › Add deploy key, title "TAKT VM Codex runner",
   tick "Allow write access", paste this PUBLIC key (it is not a secret):

$(cat /etc/codex-runner/deploy_key.pub)

3) Then turn the runner on (Run command again):  systemctl enable --now codex-runner.timer
EOF
