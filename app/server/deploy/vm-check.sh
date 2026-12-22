#!/bin/sh
# On the server itself, as root (Azure portal → the VM → Run command → RunShellScript):
#   sh /usr/local/lib/takt/vm-check.sh            checks only (safe, a few seconds)
#   sh /usr/local/lib/takt/vm-check.sh load       + load tests on the server (about 6 minutes, no cost)
# Prints no secrets, no addresses of people and no content of anyone's tasks.
# The load test uses throwaway accounts and erases them; the AI test uses the free test provider and puts the
# previous AI setting back even if the run is interrupted.
set -u
say() { printf '\n== %s\n' "$*"; }

say "Takt: services and release"
systemctl is-active takt caddy takt-deploy.timer takt-backup.timer fail2ban unattended-upgrades 2>&1 | paste -sd' ' -
curl -fsS http://127.0.0.1:8080/health; echo
uptime

say "SSH (effective settings)"
sshd -T 2>/dev/null | grep -Ei '^(passwordauthentication|pubkeyauthentication|permitrootlogin|kbdinteractiveauthentication) '
for d in /root /home/*; do
  f="$d/.ssh/authorized_keys"
  [ -f "$f" ] && echo "$f: $(grep -cE '^(ssh-|ecdsa-|sk-)' "$f") key(s)"
done
echo "SSH host key fingerprints:"; for k in /etc/ssh/ssh_host_*_key.pub; do ssh-keygen -lf "$k"; done

say "Firewall, intrusion blocking, updates"
ufw status | head -12
fail2ban-client status sshd 2>/dev/null | grep -E 'Currently banned|Total banned' || echo "fail2ban: no sshd jail"
grep -h '^APT::Periodic::Unattended-Upgrade' /etc/apt/apt.conf.d/20auto-upgrades 2>/dev/null
[ -f /var/run/reboot-required ] && echo "a reboot is pending for updates" || echo "no reboot pending"

say "Listening ports (public must be only 22, 80, 443; the app only on 127.0.0.1)"
ss -tlnH | awk '{print $4}' | sort -u

say "Memory, disk, backups"
free -m | head -2
df -h / | tail -1
ls -la /var/backups/takt 2>/dev/null | tail -4
cat /var/backups/takt/last-backup.json 2>/dev/null; echo

[ "${1:-}" = "load" ] || { say "Done (add 'load' to also run the load tests)"; exit 0; }

PY=/opt/takt/current/venv/bin/python
LT=/opt/takt/current/app/server/tools/load_test.py
AI=/var/lib/takt/ai.json
SAVED=$(mktemp)
if [ -f "$AI" ]; then cp -p "$AI" "$SAVED"; HAD=1; else HAD=0; fi
restore() {
  if [ "$HAD" = 1 ]; then cp -p "$SAVED" "$AI"; else rm -f "$AI"; fi
  rm -f "$SAVED"
  echo "AI setting restored: $(curl -fsS http://127.0.0.1:8080/admin/ai | head -c 200)"
}
trap restore EXIT
trap "exit 1" INT TERM
# A direct request from the server itself (no proxy headers) is trusted: no per-address limit, metrics readable.
export TAKT_ADMIN_TOKEN=local

say "Load 1: on the server, straight to the app, no AI (10 → 200 people without pauses; stops itself past p95 2 s or 1% errors)"
$PY "$LT" http://127.0.0.1:8080 --users 10,50,100,200 --seconds 20

say "Load 2: 500 people with pauses of about 1 s between actions"
$PY "$LT" http://127.0.0.1:8080 --users 500 --seconds 30 --think 1

say "Load 3: AI through the free test provider (0.8 s per answer), per-person limits on"
say "  (for these seconds the server's AI is the test provider for everyone; the old setting returns at the end)"
curl -fsS -X PUT -H 'content-type: application/json' -d '{"provider":"mock","mock_latency_ms":800}' http://127.0.0.1:8080/admin/ai >/dev/null
$PY "$LT" http://127.0.0.1:8080 --users 50,100 --seconds 20 --ai

say "Load 4: through the public HTTPS address and Caddy from this machine: one address, so the server's limits apply (429 counted apart)"
unset TAKT_ADMIN_TOKEN
DOMAIN=$(cat /etc/takt/domain 2>/dev/null)
[ -n "$DOMAIN" ] && $PY "$LT" "https://$DOMAIN" --users 1,10 --seconds 20 || echo "no /etc/takt/domain"

say "After the load"
uptime; free -m | head -2
say "Done"
