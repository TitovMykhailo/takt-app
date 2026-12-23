#!/bin/bash
# Installs the Codex CLI on the TAKT VM as an isolated second developer. Run as root
# (Azure portal › VM › Run command › RunShellScript); running it again is safe.
#
# - users `codex` (runs Codex) and `codextest` (runs repository tests, no network); no sudo; own 6–8 GB disk /srv/codex;
# - Codex runs only in systemd sandboxes (codex.slice: 1 CPU, 1.4 GB, 300 processes) that hide production data,
#   backups, secrets, keys, Azure agent data and block 127.0.0.1/::1, this VM's own IPs, Azure IMDS and WireServer;
# - Codex signs in with the owner's ChatGPT account (device code). No OpenAI API key, nothing paid per token;
# - tasks come from branch agents/queue of the private repo (READ-ONLY key); results go to the separate private repo
#   takt-codex (its own write key). Both keys are readable by root only, never by Codex;
# - the queue stays OFF until `codex-activate` has run the real self-test and every required check passed;
# - this script prints no secrets: only a one-time ChatGPT device code (15 min) and two PUBLIC keys.
set -euo pipefail
CODEX_VERSION=0.179.0
NODE_MAJOR=22
SRC_DIR=$(cd "$(dirname "$0")" && pwd)
cd /   # commands run as codex must never start in a directory only root can read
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
echo "TAKT before: $(curl -fsS -m 5 http://127.0.0.1:8080/ready >/dev/null && echo ok || echo down)"
echo "unprivileged user namespaces: kernel.unprivileged_userns_clone=$(sysctl -n kernel.unprivileged_userns_clone 2>/dev/null || echo n/a), apparmor_restrict_unprivileged_userns=$(sysctl -n kernel.apparmor_restrict_unprivileged_userns 2>/dev/null || echo n/a)"

say "Packages"
export DEBIAN_FRONTEND=noninteractive
# needrestart must never restart services (it restarted takt.service once): list only.
export NEEDRESTART_MODE=l NEEDRESTART_SUSPEND=1
apt-get update -qq
apt-get install -y -qq git python3-venv python3-pip jq xz-utils bubblewrap ca-certificates curl openssh-client >/dev/null
echo "git $(git --version | cut -d' ' -f3), python $(python3 --version | cut -d' ' -f2), bwrap $(bwrap --version 2>/dev/null | cut -d' ' -f2)"

say "Node.js $NODE_MAJOR (official tarball, checksum verified)"
if ! grep -q "^v$NODE_MAJOR\." <<<"$(/opt/node/bin/node --version 2>/dev/null)"; then
  tmp=$(mktemp -d)
  curl -fsSL "https://nodejs.org/dist/latest-v$NODE_MAJOR.x/SHASUMS256.txt" -o "$tmp/SHASUMS256.txt"
  tarball=$(awk '/linux-x64\.tar\.xz$/{print $2}' "$tmp/SHASUMS256.txt")
  curl -fsSL "https://nodejs.org/dist/latest-v$NODE_MAJOR.x/$tarball" -o "$tmp/$tarball"
  (cd "$tmp" && grep " $tarball\$" SHASUMS256.txt | sha256sum -c -)
  tar -xJf "$tmp/$tarball" -C /opt
  ln -sfn "/opt/${tarball%.tar.xz}" /opt/node
  rm -rf "$tmp"
fi
echo "node $(/opt/node/bin/node --version)"

say "Codex CLI $CODEX_VERSION (npm, integrity checked by npm)"
# The npm launcher starts with `#!/usr/bin/env node`: /usr/local/bin/codex is a wrapper that brings its own node.
printf '#!/bin/sh\nPATH=/opt/node/bin:$PATH exec /opt/codex/bin/codex "$@"\n' > /usr/local/bin/codex.new
chmod 755 /usr/local/bin/codex.new; mv -f /usr/local/bin/codex.new /usr/local/bin/codex
if ! grep -q "$CODEX_VERSION" <<<"$(/usr/local/bin/codex --version 2>/dev/null)"; then
  PATH=/opt/node/bin:$PATH npm install -g --prefix /opt/codex --no-fund --no-audit "@openai/codex@$CODEX_VERSION" >/dev/null
fi
/usr/local/bin/codex --version

say "Users codex and codextest, own disk"
id codex >/dev/null 2>&1 || useradd --system --user-group --home-dir /srv/codex --no-create-home --shell /bin/bash codex
id codextest >/dev/null 2>&1 || useradd --system --no-user-group --gid codex --home-dir /srv/codex --no-create-home --shell /usr/sbin/nologin codextest
for u in codex codextest; do for g in sudo adm admin wheel lxd docker; do gpasswd -d "$u" "$g" >/dev/null 2>&1 || true; done; done
IMG=/var/lib/codex-disk.img
if [ ! -f "$IMG" ]; then
  size=6; [ "$avail_gb" -ge 20 ] && size=8
  fallocate -l "${size}G" "$IMG"; chmod 600 "$IMG"; mkfs.ext4 -q -L codex "$IMG"
fi
mkdir -p /srv/codex
grep -q "^$IMG " /etc/fstab || echo "$IMG /srv/codex ext4 loop,nosuid,nodev,noatime 0 2" >> /etc/fstab
mountpoint -q /srv/codex || mount /srv/codex
chown codex:codex /srv/codex; chmod 750 /srv/codex
# Created as codex, never by root: on a re-run root must not follow links codex may have planted.
runuser -u codex -- sh -c 'umask 027; mkdir -p /srv/codex/inbox /srv/codex/out /srv/codex/wt; mkdir -p -m 700 /srv/codex/.codex; chmod 700 /srv/codex/.codex'
runuser -u codex -- env HOME=/srv/codex git config --global safe.directory /var/lib/codex-runner/takt.git
runuser -u codex -- env HOME=/srv/codex git config --global user.name "Codex (TAKT VM)"
runuser -u codex -- env HOME=/srv/codex git config --global user.email "codex@takt.invalid"
df -h /srv/codex | tail -1

say "Production data closed to everyone else"
for p in /var/lib/takt /etc/takt /var/backups/takt; do if [ -e "$p" ]; then chmod o-rwx "$p"; ls -ld "$p"; fi; done
for h in /home/*; do if [ -d "$h" ]; then chmod o-rwx "$h"; fi; done

say "AppArmor: let /usr/bin/bwrap (Codex's command sandbox) use user namespaces"
# Ubuntu 24.04 restricts unprivileged user namespaces; without this bwrap loses its capabilities and Codex's sandbox
# cannot start (tested on the VM). Only this one program is allowed; the global restriction stays on.
# Undo: rm /etc/apparmor.d/codex-bwrap && systemctl reload apparmor
cat > /etc/apparmor.d/codex-bwrap <<'P'
# Lets /usr/bin/bwrap (Codex's command sandbox) use user namespaces on Ubuntu 24.04. Remove this file to undo.
abi <abi/4.0>,
include <tunables/global>
profile codex-bwrap /usr/bin/bwrap flags=(unconfined) {
  userns,
  include if exists <local/codex-bwrap>
}
P
if [ "$(sysctl -n kernel.apparmor_restrict_unprivileged_userns 2>/dev/null)" = 1 ]; then apparmor_parser -r /etc/apparmor.d/codex-bwrap && echo "profile loaded"; fi

say "Runner, limits, commands (queue OFF until codex-activate passes)"
install -d -m 755 /usr/local/lib/codex-runner
install -m 755 "$SRC_DIR"/codex-runner.sh "$SRC_DIR"/codex-phase.sh "$SRC_DIR"/codex-probe.sh "$SRC_DIR"/codex-selftest.sh /usr/local/lib/codex-runner/
install -m 644 "$SRC_DIR"/codex-lib.sh "$SRC_DIR"/codex-report.schema.json /usr/local/lib/codex-runner/
install -m 755 "$SRC_DIR"/codex-off "$SRC_DIR"/codex-status "$SRC_DIR"/codex-activate /usr/local/sbin/
install -m 644 "$SRC_DIR"/codex.slice "$SRC_DIR"/codex-runner.service "$SRC_DIR"/codex-runner.timer /etc/systemd/system/
install -d -m 700 /etc/codex-runner /var/lib/codex-runner/state /var/lib/codex-runner/logs
install -d -m 755 /var/lib/codex-runner
install -m 600 "$SRC_DIR/runner.env.example" /etc/codex-runner/runner.env
touch /etc/codex-runner/disabled
systemctl daemon-reload
systemctl disable --now codex-runner.timer >/dev/null 2>&1 || true
rm -f /etc/codex-runner/deploy_key /etc/codex-runner/deploy_key.pub   # the single key of the first version is not used

say "GitHub keys (root only): read-only for takt, write for takt-codex"
# GitHub's published ed25519 host key, fingerprint SHA256:+DiY3wvvV6TuJJhbpZisF/zLDA0zPMSvHdkr4UvCOqU
echo "github.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl" > /etc/codex-runner/known_hosts
for k in read write; do
  [ -f "/etc/codex-runner/${k}_key" ] || ssh-keygen -q -t ed25519 -N "" -C "takt-vm-codex-$k" -f "/etc/codex-runner/${k}_key"
  chmod 600 "/etc/codex-runner/${k}_key"
done

say "Codex sign-in (ChatGPT account, device code)"
if grep -qi chatgpt <<<"$(runuser -u codex -- env HOME=/srv/codex CODEX_HOME=/srv/codex/.codex /usr/local/bin/codex login status 2>&1)"; then
  echo "already signed in with ChatGPT"
else
  systemctl stop codex-login 2>/dev/null || true; systemctl reset-failed codex-login 2>/dev/null || true
  systemd-run --unit=codex-login --uid=codex --gid=codex -p Slice=codex.slice -p RuntimeMaxSec=1000 \
    -E HOME=/srv/codex -E CODEX_HOME=/srv/codex/.codex -E NO_COLOR=1 /usr/local/bin/codex login --device-auth >/dev/null
  sleep 12
  journalctl -u codex-login --no-pager -o cat | grep -vE '^\s*$' | tail -12
  echo "(one-time code, expires in 15 minutes; nothing permanent is shown)"
fi

echo; echo "TAKT after: $(curl -fsS -m 5 http://127.0.0.1:8080/ready >/dev/null && echo ok || echo down)"
echo
echo "================ PUBLIC KEYS (not secret) ================"
echo "KEY 1 -> github.com/TitovMykhailo/takt, Deploy key, title 'TAKT VM Codex read', WITHOUT write access:"
cat /etc/codex-runner/read_key.pub
echo
echo "KEY 2 -> github.com/TitovMykhailo/takt-codex, Deploy key, title 'TAKT VM Codex results', WITH write access:"
cat /etc/codex-runner/write_key.pub
echo "==========================================================="
echo "Queue: OFF. After the sign-in and both keys run:  codex-activate"
