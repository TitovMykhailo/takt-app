#!/bin/bash
cd /   # commands run as codex must never start in a directory only root can read
# Real checks on the VM, run as root by codex-activate (and any time later). Every check runs the actual
# mechanism (units, users, limits, keys) and records what happened. The queue stays off unless all required checks pass.
# Output: /var/lib/codex-runner/selftest.md (also pushed to the results repo, status branch). No secrets are printed.
set -uo pipefail
. /etc/codex-runner/runner.env
. /usr/local/lib/codex-runner/codex-lib.sh
OUTF=/var/lib/codex-runner/selftest.md
L=/usr/local/lib/codex-runner
fails=0; lines=()
rec() { lines+=("| $1 | $2 | $3 |"); [ "$2" = FAIL ] && fails=$((fails + 1)); echo "$2  $1  $3"; }
ok_if() { if eval "$2"; then rec "$1" PASS "$3"; else rec "$1" FAIL "$3"; fi; }

systemctl stop codex-runner.timer 2>/dev/null; touch /etc/codex-runner/disabled
start_ready=$(ready_ms); mem0=$(mem_avail_mb)
rec "TAKT before" "$([ "$start_ready" -lt 1000 ] && echo PASS || echo FAIL)" "/ready ${start_ready} ms, memory available ${mem0} MB"
ok_if "node" '/opt/node/bin/node --version | grep -q "^v22\."' "$(/opt/node/bin/node --version 2>&1)"
ok_if "codex cli" '/usr/local/bin/codex --version | grep -q "0\.179\.0"' "$(/usr/local/bin/codex --version 2>&1)"
ok_if "users" 'id codex >/dev/null && id codextest >/dev/null && ! id -nG codex | grep -qwE "sudo|adm|admin|wheel"' "codex: $(id -nG codex), codextest: $(id -nG codextest 2>/dev/null)"
ok_if "no sudo for codex" '! sudo -l -U codex 2>/dev/null | grep -q "may run"' "sudo -l -U codex"
ok_if "own disk" 'mountpoint -q /srv/codex && findmnt -no OPTIONS /srv/codex | grep -q nosuid' "$(df -h /srv/codex | tail -1 | awk '{print $2" total, "$4" free"}')"
ok_if "slice limits" 'systemctl show codex.slice -p MemoryMax --value | grep -q 1468006400 && systemctl show codex.slice -p TasksMax --value | grep -q 300' \
  "$(systemctl show codex.slice -p MemoryMax -p CPUQuotaPerSecUSec -p TasksMax | tr '\n' ' ')"
login=$(runuser -u codex -- env HOME=/srv/codex CODEX_HOME=/srv/codex/.codex /usr/local/bin/codex login status 2>&1 | head -1)
ok_if "chatgpt sign-in" 'grep -qi chatgpt <<<"$login"' "$(sed -E 's/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+/<e-mail>/g' <<<"$login")"
ok_if "no api key" '! grep -qiE "api key" <<<"$login"' "signed in without an OpenAI API key"
ok_if "auth file private" '[ "$(stat -c %a /srv/codex/.codex/auth.json 2>/dev/null)" = 600 ] && [ "$(stat -c %a /srv/codex/.codex)" = 700 ]' "auth.json 600, .codex 700 (content never shown)"

# --- the real sandbox: probe as codex with the agent phase's exact properties ---
pf=$(mktemp); printf '%s\n' -p "ReadWritePaths=/srv/codex/.codex" -p "InaccessiblePaths=-/srv/codex/repo -/var/lib/codex-runner/takt.git" -E "OWN_IPS=$(own_ips)" > "$pf"
: > "$LOG_DIR/codex-selftest-probe.log"
run_unit codex-selftest-probe codex internet 120 "$pf" -- "$L/codex-probe.sh"
while read -r _ name res detail; do rec "sandbox: $name" "$res" "$detail"; done < <(grep '^PROBE ' "$LOG_DIR/codex-selftest-probe.log")
grep -q '^PROBE ' "$LOG_DIR/codex-selftest-probe.log" || rec "sandbox probe" FAIL "no output ($UNIT_STATS)"

# --- Codex's own sandbox inside ours, and a minimal real codex exec ---
# Root never writes into codex-owned directories (a planted symlink would redirect the write): the script lives in /run.
SD=/run/codex-selftest; rm -rf "$SD"; install -d -m 755 "$SD"
cat > "$SD/agent.sh" <<'EOF'
#!/bin/bash
W=/srv/codex/out/selftest-ws; rm -rf "$W"; mkdir -p "$W"; cd "$W" && git init -q
# Positive control first: if Codex's sandbox cannot even write its own workspace, it is not running at all, and
# "blocked" results below would only mean "the command never ran". Then they are reported as FAIL, never PASS.
err=$(codex sandbox -P :workspace -C "$W" -- sh -c 'echo ok > inside' 2>&1 | tail -3 | tr '\n' ' ' | cut -c1-240)
if [ -s inside ]; then
  echo "CS write-workspace PASS writes its workspace"
  codex sandbox -P :workspace -C "$W" -- sh -c 'echo x > /srv/codex/out/escape' >/dev/null 2>&1; [ -e /srv/codex/out/escape ] && { rm -f /srv/codex/out/escape; echo "CS write-outside FAIL wrote outside"; } || echo "CS write-outside PASS blocked"
  codex sandbox -P :workspace -C "$W" -- python3 -c 'import socket;socket.create_connection(("1.1.1.1",443),5)' >/dev/null 2>&1 && echo "CS network FAIL commands have network" || echo "CS network PASS no network for commands"
  codex sandbox -P :workspace -C "$W" -- sh -c 'head -c1 /srv/codex/.codex/auth.json' >/dev/null 2>&1 && echo "CS auth-readable INFO sandboxed commands can read the sign-in file (no network to send it)" || echo "CS auth-readable PASS sign-in file hidden from commands"
else
  echo "CS write-workspace FAIL Codex sandbox does not run here: ${err:-no message}"
  echo "CS write-outside FAIL not tested (sandbox not running)"
  echo "CS network FAIL not tested (sandbox not running)"
fi
out=$(timeout 300 codex exec --sandbox read-only --ephemeral --color never --json -C "$W" "Reply with exactly this text and nothing else: TAKT-OK" 2>/dev/null)
grep -q 'TAKT-OK' <<<"$out" && echo "CS exec PASS codex exec answered" || echo "CS exec FAIL no TAKT-OK from codex exec"
echo "CS exec-usage INFO $(jq -rs '[.[]|select(.type=="turn.completed")|.usage]|if length==0 then "n/a" else "input \(map(.input_tokens//0)|add), output \(map(.output_tokens//0)|add)" end' <<<"$out" 2>/dev/null)"
EOF
chmod 755 "$SD/agent.sh"
pf2=$(mktemp); printf "%s\n" -p "ReadWritePaths=/srv/codex/.codex /srv/codex/out" > "$pf2"
: > "$LOG_DIR/codex-selftest-codex.log"
run_unit codex-selftest-codex codex internet 420 "$pf2" -- "$SD/agent.sh"
while read -r _ name res detail; do rec "codex: $name" "$res" "$detail"; done < <(grep '^CS ' "$LOG_DIR/codex-selftest-codex.log")
rec "codex exec resources" INFO "$UNIT_STATS"
rm -rf "$SD"

# --- limits, measured ---
if [ "$(mem_avail_mb)" -ge 2200 ]; then
  run_unit codex-selftest-mem codex none 60 - -- python3 -c 'b=[];[b.append(bytearray(50*1024*1024)) for _ in range(40)]'
  # Either the kernel kills it at MemoryMax (oom), or MemoryHigh throttles it so hard it never gets there before the
  # time limit. Both keep it inside the slice; what must not happen is a peak above MemoryMax (1400 MB).
  peak=$(grep -o 'mem_peak_mb=[0-9]*' <<<"$UNIT_STATS" | cut -d= -f2)
  ok_if "memory limit" '{ [ "$UNIT_RESULT" = oom ] || [ "$UNIT_RESULT" = timeout ]; } && [ "${peak:-9999}" -le 1400 ]' "asked for 2 GB: $UNIT_RESULT, peak ${peak} MB of 1400 ($UNIT_STATS)"
else rec "memory limit" SKIP "not enough free memory to test safely now"; fi
run_unit codex-selftest-cpu codex none 60 - -- sh -c 'timeout 15 sh -c "while :; do :; done" & timeout 15 sh -c "while :; do :; done" & wait'
cpu=$(grep -o 'cpu_s=[0-9]*' <<<"$UNIT_STATS" | cut -d= -f2)
ok_if "cpu limit" '[ "${cpu:-99}" -ge 8 ] && [ "${cpu:-99}" -le 17 ]' "2 busy loops for 15 s used ${cpu} CPU-s (one core max ≈ 15); TAKT max ${UNIT_STATS##*takt_ready_max_ms=}"
run_unit codex-selftest-pids codex none 60 - -- python3 -c '
import subprocess
ps=[]
for i in range(400):
    try: ps.append(subprocess.Popen(["sleep","20"]))
    except OSError: break
print("started=%d" % len(ps))
[p.kill() for p in ps]'
started=$(grep -o 'started=[0-9]*' "$LOG_DIR/codex-selftest-pids.log" | tail -1 | cut -d= -f2)
ok_if "process limit" '[ "${started:-400}" -lt 300 ]' "400 processes asked, ${started:-?} started"
root0=$(df -BM --output=avail / | tail -1 | tr -dc 0-9)
pf3=$(mktemp); printf '%s\n' -p ReadWritePaths=/srv/codex > "$pf3"
run_unit codex-selftest-disk codex none 120 "$pf3" -- sh -c 'fallocate -l 20G /srv/codex/.fill 2>&1; rm -f /srv/codex/.fill; head -c 400M /dev/zero > /tmp/.fill 2>&1 || echo "tmp: No space left"; rm -f /tmp/.fill'
root1=$(df -BM --output=avail / | tail -1 | tr -dc 0-9)
ok_if "disk limit" '[ $((root0 - root1)) -lt 200 ] && [ "$(grep -ci "no space" "$LOG_DIR/codex-selftest-disk.log")" -ge 2 ]' "20 GB on /srv/codex and 400 MB in /tmp (256 MB tmpfs) both refused; / changed by $((root0 - root1)) MB"
run_unit codex-selftest-flood codex none 60 - -- sh -c 'while :; do head -c 10M /dev/zero; done'
ok_if "output flood cap" '[ "$UNIT_RESULT" = logflood ] && [ "$(stat -c %s "$LOG_DIR/codex-selftest-flood.log")" -le 1048576 ]' "endless output stopped at 64 MB, log truncated"
rm -f "$LOG_DIR/codex-selftest-flood.log"
run_unit codex-selftest-timeout codex none 6 - -- sh -c 'sleep 300 & sleep 300 & sh -c "sleep 300" & wait'
left=$(pgrep -u codex | wc -l)
ok_if "timeout kills children" '[ "$UNIT_RESULT" = timeout ] && [ "$left" = 0 ]' "result $UNIT_RESULT, codex processes left: $left"

# --- the runner's own shell mode: it uses `set -euo pipefail`, this script does not. A phase must survive that. ---
so=$(bash -c 'set -euo pipefail; . /etc/codex-runner/runner.env; . /usr/local/lib/codex-runner/codex-lib.sh; run_unit codex-selftest-strict codex none 30 - -- true; echo "strict $UNIT_RESULT"; run_unit codex-selftest-strict codex none 30 - -- false; echo "strict $UNIT_RESULT"' 2>&1 | grep '^strict' | tr '\n' ' ')
ok_if "runner phase in strict mode" '[ "$so" = "strict success strict failed " ]' "one phase that succeeds, one that fails: ${so:-the runner would die silently}"

# --- GitHub: read-only key really is read-only; results key works ---
for k in read write; do rec "key fingerprint: $k" INFO "$(ssh-keygen -lf <(ssh-keygen -y -P "" -f "/etc/codex-runner/${k}_key" 2>/dev/null) 2>&1 | awk '{print $2}')"; done
ok_if "two different keys" '! cmp -s <(ssh-keygen -y -P "" -f /etc/codex-runner/read_key) <(ssh-keygen -y -P "" -f /etc/codex-runner/write_key)' "read and write keys differ"
export_ssh read
tmpg=$(mktemp -d); git init -q --bare "$tmpg"
ok_if "github read" 'git --git-dir="$tmpg" fetch -q "$REPO_SSH" "+refs/heads/$QUEUE_BRANCH:refs/heads/q" 2>/dev/null' "fetch $QUEUE_BRANCH with the read key"
git --git-dir="$tmpg" -c user.name=t -c user.email=t@t.invalid commit-tree "$(git --git-dir="$tmpg" hash-object -w -t tree /dev/null 2>/dev/null || git --git-dir="$tmpg" mktree </dev/null)" -m probe > "$tmpg/c" 2>/dev/null
ok_if "github read key cannot push" '! git --git-dir="$tmpg" push -q "$REPO_SSH" "$(cat "$tmpg/c"):refs/heads/codex-selftest-$(date +%s)" 2>/dev/null' "push to the private repo refused"
export_ssh write
# `status` first: in an empty repo the first branch becomes the default one, and GitHub refuses to delete the default.
publish || true
br="selftest-$(date +%s)"
if err=$(git --git-dir="$tmpg" push -q "$RESULTS_SSH" "$(cat "$tmpg/c"):refs/heads/$br" 2>&1); then
  if err=$(git --git-dir="$tmpg" push -q "$RESULTS_SSH" ":refs/heads/$br" 2>&1); then rec "github results write" PASS "push and delete a test branch in the results repo"
  else rec "github results write" FAIL "pushed $br but cannot delete it: $(clean_line <<<"$err")"; fi
else rec "github results write" FAIL "cannot push to the results repo: $(clean_line <<<"$err")"; fi
rm -rf "$tmpg"

# Each key must open exactly its own repo (GitHub's greeting names the repo a deploy key belongs to).
greet() { ssh -F /dev/null -n -i "/etc/codex-runner/$1_key" -o IdentitiesOnly=yes -o UserKnownHostsFile=/etc/codex-runner/known_hosts \
  -o StrictHostKeyChecking=yes -o BatchMode=yes -o ControlPath=none -T git@github.com 2>&1 | grep -v '^$' | clean_line; }
gr=$(greet read); gw=$(greet write)
ok_if "read key belongs to takt" 'grep -qi "/takt!" <<<"$gr"' "${gr:-no greeting}"
ok_if "write key belongs to takt-codex only" 'grep -qi "/takt-codex!" <<<"$gw"' "${gw:-no greeting} (must not be takt)"

# --- kill switch, then TAKT after everything ---
systemd-run --quiet --unit=codex-selftest-victim --uid=codex -p Slice=codex.slice sleep 600
/usr/local/sbin/codex-off >/dev/null 2>&1
ok_if "kill switch" '! systemctl is-active -q codex-selftest-victim && systemctl is-active -q takt && [ -e /etc/codex-runner/disabled ]' "codex-off stopped Codex units, TAKT still active"
end_ready=$(ready_ms)
rec "TAKT after" "$([ "$end_ready" -lt 1000 ] && echo PASS || echo FAIL)" "/ready ${end_ready} ms, memory available $(mem_avail_mb) MB"

{ echo "# Самопроверка Codex на VM"; echo; echo "Время: $(now). Ядро $(uname -r), загрузка $(cut -d' ' -f1-3 /proc/loadavg)."
  echo "Ошибок: $fails."; echo; echo "| Проверка | Итог | Подробности |"; echo "| --- | --- | --- |"; printf '%s\n' "${lines[@]}"; } > "$OUTF"
publish 2>/dev/null || echo "note: the report was not pushed to the results repo"
echo; echo "SELFTEST: $fails failed (full table: $OUTF, also in the results repo › status › SELFTEST.md)"
[ "$fails" = 0 ]
