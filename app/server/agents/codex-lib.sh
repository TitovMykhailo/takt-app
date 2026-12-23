#!/bin/bash
# Shared by the runner and the self-test, so the self-test checks exactly the sandbox the runner uses.
# Sourced by root scripts only.

CODEX_HOME_DIR=/srv/codex
STATE_DIR=/var/lib/codex-runner/state
LOG_DIR=/var/lib/codex-runner/logs
MIRROR=/var/lib/codex-runner/takt.git
STATUS_WT=/var/lib/codex-runner/status
BASE_PATH=/opt/node/bin:/opt/codex/bin:/usr/local/bin:/usr/bin:/bin

# Hidden from every Codex unit: production data, backups, secrets, keys, Azure agent data, root's and people's homes,
# logs, the runner's own state, and sockets of root daemons.
HIDDEN="-/var/lib/takt -/etc/takt -/var/backups -/etc/codex-runner -/var/lib/codex-runner/state -/var/lib/codex-runner/logs \
-/var/lib/codex-runner/status -/opt/takt -/etc/caddy -/var/lib/caddy -/etc/ssh -/root -/var/log -/var/lib/waagent -/var/lib/cloud \
-/etc/sudoers -/etc/sudoers.d -/run/dbus -/run/systemd/private -/run/snapd.socket -/run/snapd-snap.socket -/run/docker.sock \
-/run/containerd -/run/sudo -/var/lib/sudo"

# The common sandbox. Network rules are added per phase. No ProcSubset=pid: Codex's bwrap must read
# /proc/sys/kernel/overflowuid (tested on the VM); other processes stay hidden by ProtectProc=invisible.
sandbox_props() {
  printf '%s\n' -p Slice=codex.slice -p NoNewPrivileges=yes -p ProtectSystem=strict -p ProtectHome=yes \
    -p "TemporaryFileSystem=/tmp:size=256M,mode=1777" -p PrivateDevices=yes -p PrivateIPC=yes -p ProtectKernelTunables=yes -p ProtectKernelModules=yes \
    -p ProtectKernelLogs=yes -p ProtectControlGroups=yes -p ProtectClock=yes -p ProtectHostname=yes -p RestrictSUIDSGID=yes \
    -p LockPersonality=yes -p RestrictRealtime=yes -p CapabilityBoundingSet= -p AmbientCapabilities= \
    -p ProtectProc=invisible -p "RestrictAddressFamilies=AF_UNIX AF_INET AF_INET6 AF_NETLINK" \
    -p "InaccessiblePaths=$HIDDEN" -p UMask=0027 -p KillMode=control-group -p TimeoutStopSec=20
}
# Internet yes, but nothing on this machine (127.0.0.1 and ::1: the TAKT API trusts loopback as admin; Caddy's admin
# API on :2019), no Azure metadata (169.254.169.254) and no Azure WireServer (168.63.129.16). DNS stub allowed.
# Also this VM's own addresses (private and public): no way round to sshd (password login is still on) or to TAKT.
own_ips() {
  { hostname -I 2>/dev/null | tr ' ' '\n'; d=$(cat /etc/takt/domain 2>/dev/null); [ -n "$d" ] && getent ahosts "$d" | awk '{print $1}'; } \
    | grep -E '^[0-9a-f.:]+$' | sort -u | while read -r a; do case "$a" in *:*) echo "$a/128" ;; *) echo "$a/32" ;; esac; done | tr '\n' ' '
}
# systemd-run (systemd 255) does not take the words localhost/link-local/multicast here, only prefixes:
# loopback 127.0.0.0/8 ::1, link-local 169.254.0.0/16 fe80::/10 (Azure IMDS), multicast 224.0.0.0/4 ff00::/8.
LOCAL_NETS="127.0.0.0/8 ::1/128 169.254.0.0/16 fe80::/10 224.0.0.0/4 ff00::/8 168.63.129.16/32"
net_internet() { printf '%s\n' -p "IPAddressDeny=$LOCAL_NETS $(own_ips)" -p "IPAddressAllow=127.0.0.53/32"; }
net_none() { printf '%s\n' -p "IPAddressDeny=any"; }

# run_unit <unit> <user> <net:internet|none> <seconds> <extra props file or -> -- cmd...
# Starts a transient unit, watches production while it runs, stops it (whole cgroup) on timeout or when TAKT suffers.
# Sets UNIT_RESULT (success|timeout|prod|failed|oom) and records MemoryPeak/CPU in UNIT_STATS.
run_unit() {
  local unit=$1 user=$2 net=$3 secs=$4 extra=$5; shift 6
  local props; mapfile -t props < <(sandbox_props; [ "$net" = none ] && net_none || net_internet; [ "$extra" != - ] && cat "$extra")
  mkdir -p "$LOG_DIR"
  # Stopping or resetting a unit that does not exist returns an error; the runner uses `set -e`, so it must not count.
  systemctl stop "$unit" 2>/dev/null || true; systemctl reset-failed "$unit" 2>/dev/null || true
  local err
  err=$(systemd-run --quiet --unit="$unit" --uid="$user" --gid=codex "${props[@]}" -p RuntimeMaxSec="$secs" \
    -p StandardOutput="append:$LOG_DIR/$unit.log" -p StandardError="append:$LOG_DIR/$unit.log" \
    -E HOME=$CODEX_HOME_DIR -E CODEX_HOME=$CODEX_HOME_DIR/.codex -E PATH=$BASE_PATH -E LANG=C.UTF-8 \
    -E PYTHONDONTWRITEBYTECODE=1 -E NO_COLOR=1 "$@" 2>&1) || { UNIT_RESULT=failed; UNIT_STATS="did not start: $(tr '\n' ' ' <<<"$err" | cut -c1-300)"; return; }
  local bad=0 lat_max=0 samples=0 lat tick=0 cpu_seen=0 peak_seen=0
  UNIT_RESULT=""
  while :; do
    local st; st=$(systemctl show -p ActiveState --value "$unit")
    case "$st" in active|activating|reloading|deactivating) ;; *) break ;; esac
    sleep 2; tick=$((tick + 1))
    # Sample usage while the unit is alive: systemd drops the counters of a unit that exited successfully.
    local c m; c=$(systemctl show -p CPUUsageNSec --value "$unit"); m=$(systemctl show -p MemoryPeak --value "$unit")
    [[ "$c" =~ ^[0-9]+$ ]] && [ "$c" -gt "$cpu_seen" ] && cpu_seen=$c
    [[ "$m" =~ ^[0-9]+$ ]] && [ "$m" -gt "$peak_seen" ] && peak_seen=$m
    # Output goes to a root-owned file on /: cap it so a flood cannot fill TAKT's disk (checked every 2 s).
    if [ "$(stat -c %s "$LOG_DIR/$unit.log" 2>/dev/null || echo 0)" -gt 67108864 ]; then UNIT_RESULT=logflood; systemctl stop "$unit" || true; truncate -s 1M "$LOG_DIR/$unit.log"; break; fi
    [ $((tick % 5)) = 0 ] || continue
    lat=$(ready_ms); samples=$((samples + 1)); [ "$lat" -gt "$lat_max" ] && lat_max=$lat
    if [ "$lat" -ge 1500 ] || [ "$(mem_avail_mb)" -lt 350 ]; then bad=$((bad + 1)); else bad=0; fi
    if [ "$bad" -ge 2 ]; then UNIT_RESULT=prod; systemctl stop "$unit" || true; break; fi
    if [ -n "${CANCEL_CHECK:-}" ] && $CANCEL_CHECK; then UNIT_RESULT=cancelled; systemctl stop "$unit" || true; break; fi
  done
  local res code peak cpu
  res=$(systemctl show -p Result --value "$unit"); code=$(systemctl show -p ExecMainStatus --value "$unit")
  peak=$(systemctl show -p MemoryPeak --value "$unit"); cpu=$(systemctl show -p CPUUsageNSec --value "$unit")
  [[ "$peak" =~ ^[0-9]+$ ]] || peak=0; [[ "$cpu" =~ ^[0-9]+$ ]] || cpu=0; [[ "$code" =~ ^[0-9]+$ ]] || code=0
  [ "$peak" -ge "$peak_seen" ] || peak=$peak_seen; [ "$cpu" -ge "$cpu_seen" ] || cpu=$cpu_seen
  if [ -z "$UNIT_RESULT" ]; then
    case "$res" in success) UNIT_RESULT=success ;; timeout) UNIT_RESULT=timeout ;; oom-kill) UNIT_RESULT=oom ;; *) UNIT_RESULT=failed ;; esac
  fi
  UNIT_STATS="result=$res exit=$code mem_peak_mb=$(( peak / 1048576 )) cpu_s=$(( cpu / 1000000000 )) takt_ready_max_ms=$lat_max samples=$samples"
  systemctl stop "$unit" 2>/dev/null || true; systemctl reset-failed "$unit" 2>/dev/null || true
  # Nothing of the codex users may survive a unit.
  pkill -KILL -u codex 2>/dev/null || true; pkill -KILL -u codextest 2>/dev/null || true
}

mem_avail_mb() { awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo; }
ready_ms() {  # latency of TAKT's /ready in ms; 9999 when it does not answer
  local t; t=$(curl -fsS -o /dev/null -m 3 -w '%{time_total}' http://127.0.0.1:8080/ready 2>/dev/null) || { echo 9999; return; }
  awk -v t="$t" 'BEGIN{print int(t*1000)}'
}
# Production first: Codex starts only when TAKT is healthy and the VM has room. Prints the reason when not.
prod_ok() {
  systemctl is-active -q takt || { echo "takt.service is not active"; return 1; }
  systemctl is-active -q takt-deploy.service && { echo "a TAKT update is running"; return 1; }
  [ -e /run/takt-update.lock ] && ! flock -n /run/takt-update.lock true && { echo "a TAKT update holds its lock"; return 1; }
  local m; m=$(mem_avail_mb); [ "$m" -ge 1200 ] || { echo "only $m MB memory available"; return 1; }
  local l; l=$(awk '{print $1}' /proc/loadavg); awk -v l="$l" 'BEGIN{exit !(l < 1.5)}' || { echo "load average $l"; return 1; }
  local d; d=$(df -BM --output=avail / | tail -1 | tr -dc 0-9); [ "$d" -ge 3000 ] || { echo "only $d MB free on /"; return 1; }
  local s; s=$(df -BM --output=avail $CODEX_HOME_DIR | tail -1 | tr -dc 0-9); [ "$s" -ge 800 ] || { echo "only $s MB free on /srv/codex"; return 1; }
  local a b c; a=$(ready_ms); b=$(ready_ms); c=$(ready_ms)
  local med; med=$(printf '%s\n' "$a" "$b" "$c" | sort -n | sed -n 2p); [ "$med" -lt 300 ] || { echo "TAKT /ready takes $med ms"; return 1; }
  return 0
}

# Reads a file inside /srv/codex AS THE CODEX USER (root never follows links Codex may have planted) into stdout.
as_codex_cat() { runuser -u codex -- cat -- "$1"; }
as_codex() { runuser -u codex -- env HOME=/srv/codex "$@"; }

gitm() { git --git-dir="$MIRROR" "$@"; }
export_ssh() {  # $1: read (takt) or write (results)
  export GIT_SSH_COMMAND="ssh -F /dev/null -i /etc/codex-runner/$1_key -o ControlPath=none -o IdentitiesOnly=yes -o UserKnownHostsFile=/etc/codex-runner/known_hosts -o StrictHostKeyChecking=yes -o BatchMode=yes"
}

now() { date -u +%FT%TZ; }
log() { echo "$(now) $*" >> /var/lib/codex-runner/runner.log; }
# One short line for a public-to-Claude status: no control characters, e-mails or token-like strings, no table breaks.
clean_line() { tr -d '\000-\010\013-\037' | tr '\n|' ' /' | sed -E 's/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]+/<e-mail>/g; s/[A-Za-z0-9_-]{32,}/<…>/g' | cut -c1-240 | iconv -c -f UTF-8 -t UTF-8; }
publish() {  # the status branch of the results repo: one JSON per task, STATUS.md, latest self-test
  export_ssh write
  if [ ! -d "$STATUS_WT/.git" ]; then
    rm -rf "$STATUS_WT"; git init -q "$STATUS_WT"; git -C "$STATUS_WT" remote add origin "$RESULTS_SSH"
    git -C "$STATUS_WT" fetch -q origin status 2>/dev/null && git -C "$STATUS_WT" checkout -q -B status FETCH_HEAD || git -C "$STATUS_WT" checkout -q --orphan status
  fi
  mkdir -p "$STATUS_WT/status"
  cp "$STATE_DIR"/*.json "$STATUS_WT/status/" 2>/dev/null || true
  [ -f /var/lib/codex-runner/selftest.md ] && cp /var/lib/codex-runner/selftest.md "$STATUS_WT/SELFTEST.md"
  { echo "# Codex runner — состояние"; echo; echo "Обновлено: $(now). Таймер: $(systemctl is-enabled codex-runner.timer 2>/dev/null || echo ?)$([ -e /etc/codex-runner/disabled ] && echo ', ОТКЛЮЧЁН')"; echo
    echo "| Задание | Состояние | Причина | Попыток | Обновлено |"; echo "| --- | --- | --- | --- | --- |"
    for f in "$STATE_DIR"/*.json; do [ -e "$f" ] || continue; jq -r '"| \(.name) | \(.state) | \(.reason) | \(.attempts // 0) | \(.updated) |"' "$f"; done; } > "$STATUS_WT/STATUS.md"
  git -C "$STATUS_WT" add -A
  git -C "$STATUS_WT" -c user.name="TAKT VM runner" -c user.email=runner@takt.invalid -c commit.gpgsign=false commit -qm "status $(now)" 2>/dev/null || true
  git -C "$STATUS_WT" push -q origin HEAD:refs/heads/status 2>/dev/null || { log "status push failed"; return 1; }
}

