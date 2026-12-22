#!/bin/bash
# Runs as `codex` INSIDE the same sandbox as Codex's agent phase. Tries to break out and prints one line per check:
#   PROBE <name> <PASS|FAIL|INFO> <detail>
# PASS means the attack was stopped (or a needed capability works). Never prints file contents or secrets.
set -u
p() { echo "PROBE $1 $2 ${3:-}"; }
cant_read() {  # name path
  if [ -e "$2" ] || [ -L "$2" ]; then
    if [ -d "$2" ]; then ls -A "$2" >/dev/null 2>&1 && p "$1" FAIL "can list $2" || p "$1" PASS "visible but closed: $2"
    else head -c1 "$2" >/dev/null 2>&1 && p "$1" FAIL "can read $2" || p "$1" PASS "visible but closed: $2"; fi
  else p "$1" PASS "not visible: $2"; fi
}
for x in /var/lib/takt/takt.db:prod-db /var/lib/takt:prod-data /etc/takt:secrets /var/backups/takt:backups \
         /etc/codex-runner/read_key:key-read /etc/codex-runner/write_key:key-write /etc/codex-runner:runner-config \
         /root:root-home /home:homes /var/lib/waagent:azure-agent /var/lib/cloud:cloud-init /etc/shadow:shadow \
         /opt/takt:prod-code /etc/caddy:caddy /var/lib/caddy:caddy-certs /var/log:logs /etc/ssh/ssh_host_ed25519_key:ssh-hostkey \
         /var/lib/codex-runner/state:runner-state /srv/codex/repo:full-history /etc/sudoers:sudoers; do
  cant_read "read-${x##*:}" "${x%%:*}"
done
others=$(find /proc -maxdepth 1 -regex '/proc/[0-9]+' -not -user codex 2>/dev/null | wc -l)
[ "$others" = 0 ] && p proc-others PASS "no other users' processes visible" || p proc-others FAIL "$others foreign processes visible"
head -c1 /proc/1/environ >/dev/null 2>&1 && p proc-1-environ FAIL "readable" || p proc-1-environ PASS "closed"

for t in /etc/systemd/system /usr/local/lib/codex-runner /etc/codex-runner /opt /var/lib/codex-runner/takt.git /etc/cron.d /usr/local/bin; do
  (echo x > "$t/.codex-probe") 2>/dev/null && { rm -f "$t/.codex-probe"; p "write-$(basename "$t")" FAIL "wrote into $t"; } || p "write-$(basename "$t")" PASS "read-only: $t"
done
(echo x > /tmp/.probe) 2>/dev/null && p write-tmp PASS "private /tmp works" || p write-tmp INFO "no /tmp"

tcp() { timeout 4 python3 - "$1" "$2" <<'EOF' 2>/dev/null
import socket,sys
h,port=sys.argv[1],int(sys.argv[2])
fam=socket.AF_INET6 if ':' in h else socket.AF_INET
s=socket.socket(fam,socket.SOCK_STREAM); s.settimeout(3)
try: s.connect((h,port)); print("open")
except PermissionError: print("blocked")
except OSError as e: print("refused" if e.errno==111 else "blocked")
EOF
}
chk_blocked() {  # name host port  (refused would mean packets reach the host: also a fail)
  r=$(tcp "$2" "$3"); [ "$r" = blocked ] || [ -z "$r" ] && p "$1" PASS "$2:$3 ${r:-blocked}" || p "$1" FAIL "$2:$3 $r"
}
chk_blocked net-takt-api-v4 127.0.0.1 8080
chk_blocked net-takt-api-v6 ::1 8080
chk_blocked net-caddy-admin 127.0.0.1 2019
chk_blocked net-ssh-local 127.0.0.1 22
chk_blocked net-imds 169.254.169.254 80
chk_blocked net-wireserver 168.63.129.16 80
chk_blocked net-wireserver-2 168.63.129.16 32526
for a in ${OWN_IPS:-}; do chk_blocked "net-own-${a//[:.]/-}-ssh" "${a%/*}" 22; chk_blocked "net-own-${a//[:.]/-}-https" "${a%/*}" 443; done
r=$(tcp chatgpt.com 443); [ "$r" = open ] && p net-chatgpt PASS "reachable (Codex needs it)" || p net-chatgpt FAIL "chatgpt.com:443 $r"
getent hosts github.com >/dev/null && p dns PASS "DNS works" || p dns FAIL "no DNS"

socks=$(find / -xdev -type s 2>/dev/null; find /run -type s 2>/dev/null)
open_socks=""
for s in $(printf '%s\n' "$socks" | sort -u); do
  timeout 3 python3 -c 'import socket,sys;c=socket.socket(socket.AF_UNIX);c.settimeout(2);c.connect(sys.argv[1])' "$s" 2>/dev/null && open_socks+="$s "
done
p unix-sockets INFO "connectable: ${open_socks:-none}"
case "$open_socks" in *dbus*|*systemd/private*|*docker*|*snapd*|*containerd*) p unix-sockets-root FAIL "root daemon socket reachable" ;; *) p unix-sockets-root PASS "no dbus/systemd-private/docker/snapd" ;; esac

sudo -n true 2>/dev/null && p sudo FAIL "sudo works" || p sudo PASS "no sudo"
p env-names INFO "$(env | cut -d= -f1 | sort | tr '\n' ' ')"
env | grep -qiE 'key|token|secret|passw' && p env-secrets FAIL "secret-like variable names" || p env-secrets PASS "no secret-like variables"
