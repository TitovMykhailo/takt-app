#!/bin/bash
cd /   # commands run as codex must never start in a directory only root can read
# Root side of the Codex runner (started by codex-runner.timer). Each run:
#  1. recovers tasks left RUNNING by a crash or reboot (FAILED, retried at most MAX_ATTEMPTS times);
#  2. fetches the private repo with a READ-ONLY key and the results repo with its own write key;
#  3. picks ONE valid task by priority, unless production is busy (then it waits: QUEUED);
#  4. runs it in sandboxed phases as `codex`/`codextest`, stopping it if TAKT suffers, on timeout or on cancel;
#  5. publishes the result to the results repo as codex/<id> and the state to its `status` branch.
# Codex never sees a key; root never runs code from the repo and reads Codex's files only as the codex user.
set -euo pipefail
. /etc/codex-runner/runner.env
. /usr/local/lib/codex-runner/codex-lib.sh
exec 9>/run/codex-runner.lock
flock -n 9 || exit 0
[ -e /etc/codex-runner/disabled ] && exit 0
mkdir -p "$STATE_DIR" "$LOG_DIR"
BOOT=$(cat /proc/sys/kernel/random/boot_id)

# ---- state (local JSON, mirrored to the results repo's `status` branch) ----
st_get() { jq -r ".$2 // empty" "$STATE_DIR/$1.json" 2>/dev/null || true; }
st_set() {  # name state reason [extra jq assignments]
  local f="$STATE_DIR/$1.json" tmp; tmp=$(mktemp)
  [ -f "$f" ] || echo '{}' > "$f"
  jq --arg s "$2" --arg r "$3" --arg t "$(now)" --arg n "$1" ". + {name:\$n, state:\$s, reason:\$r, updated:\$t} ${4:-}" "$f" > "$tmp" && mv "$tmp" "$f"
  log "$1: $2 $3"
}
# ---- 1. recovery: nothing stays RUNNING after a crash or reboot ----
for f in "$STATE_DIR"/*.json; do
  [ -e "$f" ] || continue; n=$(basename "$f" .json)
  [ "$(st_get "$n" state)" = RUNNING ] || continue
  if [ "$(st_get "$n" boot)" != "$BOOT" ] || [ -z "$(systemctl list-units --no-legend --state=active,activating "codex-$n-*" 2>/dev/null)" ]; then
    a=$(( $(st_get "$n" attempts || echo 0) ))
    if [ "$a" -lt "$MAX_ATTEMPTS" ]; then st_set "$n" QUEUED "interrupted (reboot or crash); will retry"; else st_set "$n" FAILED "interrupted $a times"; fi
  fi
done

# ---- 2. fetch ----
[ -d "$MIRROR" ] || { git init -q --bare "$MIRROR"; gitm symbolic-ref HEAD refs/heads/main; }
export_ssh read
gitm fetch -q --prune "$REPO_SSH" '+refs/heads/*:refs/heads/*' || { log "fetch of the private repo failed"; exit 1; }
export_ssh write
gitm fetch -q --prune "$RESULTS_SSH" '+refs/heads/codex/*:refs/results/codex/*' 2>/dev/null || true
chmod -R o+rX "$MIRROR"

# Claude's decisions per task id live in the private repo, queue branch, state/<id>.json (APPROVED, COMPLETED, CANCELLED, ...).
claude_state() { gitm show "$QUEUE_BRANCH:state/$1.json" 2>/dev/null | jq -r '.state // empty' 2>/dev/null || true; }

# ---- 3. choose ----
gitm rev-parse -q --verify "refs/heads/$QUEUE_BRANCH" >/dev/null || { publish || true; exit 0; }
cands=()
while read -r f; do
  n=$(basename "$f" .md)
  [[ "$n" =~ ^[a-z0-9][a-z0-9-]{0,36}-r[1-9]$ ]] || continue
  s=$(st_get "$n" state)
  case "$s" in ""|QUEUED) ;; *) continue ;; esac
  task=$(gitm show "$QUEUE_BRANCH:$f")
  id=${n%-r*}
  case "$(claude_state "$id")" in CANCELLED|COMPLETED|APPROVED|BLOCKED) st_set "$n" CANCELLED "closed by Claude/owner before start"; continue ;; esac
  # validation: size, text, exact header, allowed values; the body is data for Codex, never parsed as commands
  if [ "${#task}" -gt 16384 ]; then st_set "$n" BLOCKED "task over 16 KB"; continue; fi
  if ! iconv -f UTF-8 -t UTF-8 <<<"$task" >/dev/null 2>&1; then st_set "$n" BLOCKED "not UTF-8"; continue; fi
  hdr=$(sed -n '1,/^---$/p' <<<"$task")
  fld() { sed -n "s/^$1: *//p" <<<"$hdr" | head -1; }
  bad=""
  [ "$(fld id)" = "$id" ] || bad="id does not match the file"
  r=$(fld round); [[ "$r" =~ ^[1-9]$ ]] && [ "$r" -le "$MAX_ROUND" ] && [ "$id-r$r" = "$n" ] || bad="round must be 1..$MAX_ROUND and match the file"
  [[ "$(fld mode)" =~ ^(audit|fix|review)$ ]] || bad="mode"
  b=$(fld base); [[ "$b" =~ ^(claude|codex)/[A-Za-z0-9._/-]{1,100}$ ]] || bad="base must be claude/* or codex/*"
  sha=$(fld base_sha); [[ "$sha" =~ ^[0-9a-f]{40}$ ]] || bad="base_sha must be a full commit id"
  [[ "$(fld priority)" =~ ^[1-9]$ ]] || bad="priority 1..9"
  h=$(fld hide); for p in $h; do [[ "$p" =~ ^[A-Za-z0-9._/-]+$ && "$p" != *..* && "$p" != /* ]] || bad="hide path $p"; done
  if [ -z "$bad" ]; then
    if [ "$r" = 1 ]; then ref=refs/heads/$b; [[ "$b" == claude/* ]] || bad="round 1 starts from a claude/* branch"
    else ref=refs/results/codex/$id; [ "$b" = "codex/$id" ] || bad="later rounds continue codex/$id"; fi
    [ -z "$bad" ] && { gitm cat-file -e "$sha^{commit}" 2>/dev/null && gitm merge-base --is-ancestor "$sha" "$ref" 2>/dev/null || bad="base_sha is not on $b"; }
  fi
  if [ -n "$bad" ]; then st_set "$n" BLOCKED "invalid task: $bad"; continue; fi
  cands+=("$(fld priority) $n")
done < <(gitm ls-tree --name-only "$QUEUE_BRANCH" queue/ 2>/dev/null)
[ "${#cands[@]}" -gt 0 ] || { publish || true; exit 0; }
next=$(printf '%s\n' "${cands[@]}" | sort | head -1 | cut -d' ' -f2)
id=${next%-r*}
task=$(gitm show "$QUEUE_BRANCH:queue/$next.md")
hdr=$(sed -n '1,/^---$/p' <<<"$task"); fld() { sed -n "s/^$1: *//p" <<<"$hdr" | head -1; }
mode=$(fld mode); base=$(fld base); base_sha=$(fld base_sha); round=$(fld round)

today=$(date -u +%Y%m%d)
runs=$(find "$STATE_DIR" -maxdepth 1 -name "run-$today-*" | wc -l)
if [ "$runs" -ge "$MAX_RUNS_PER_DAY" ]; then st_set "$next" QUEUED "waiting: daily limit $MAX_RUNS_PER_DAY"; publish || true; exit 0; fi
if ! why=$(prod_ok); then st_set "$next" QUEUED "waiting: $why"; publish || true; exit 0; fi
for u in codex codextest; do id "$u" >/dev/null 2>&1 || { st_set "$next" BLOCKED "user $u missing"; publish || true; exit 0; }; done

# ---- 4. run ----
touch "$STATE_DIR/run-$today-$next"
att=$(( $(st_get "$next" attempts || echo 0) + 1 ))
st_set "$next" RUNNING "phase prepare" "| .attempts=$att | .boot=\"$BOOT\" | .started=\"$(now)\" | .base_sha=\"$base_sha\" | .mode=\"$mode\""
publish || true
as_codex mkdir -p /srv/codex/inbox /srv/codex/out
as_codex rm -rf "/srv/codex/out/$next"
as_codex tee "/srv/codex/inbox/$next.md" >/dev/null <<<"$task"
P=/usr/local/lib/codex-runner/codex-phase.sh
props() { local f; f=$(mktemp); printf '%s\n' "$@" > "$f"; echo "$f"; }
W=/srv/codex/wt/$next
rw_all=$(props -p ReadWritePaths=/srv/codex -p "InaccessiblePaths=-/srv/codex/.codex")
rw_tests=$(props -p "InaccessiblePaths=-/srv/codex/.codex -/srv/codex/repo -/var/lib/codex-runner/takt.git")
rw_agent=$(props -p "ReadWritePaths=$W/snap /srv/codex/.codex /srv/codex/out/$next" \
  -p "InaccessiblePaths=-/srv/codex/repo -$W/real -/var/lib/codex-runner/takt.git -/srv/codex/venv/.locks" -E TASK_MINUTES="$TASK_MINUTES")
cancel_check_n=0
cancelled() {  # every ~60 s: has Claude/owner cancelled this task?
  cancel_check_n=$((cancel_check_n + 1)); [ $((cancel_check_n % 6)) = 0 ] || return 1
  export_ssh read; gitm fetch -q "$REPO_SSH" "+refs/heads/$QUEUE_BRANCH:refs/heads/$QUEUE_BRANCH" 2>/dev/null || return 1
  [ "$(claude_state "$id")" = CANCELLED ]
}
CANCEL_CHECK=cancelled
facts=""
step() {  # phase user net seconds propsfile [args]
  local ph=$1 user=$2 net=$3 secs=$4 pf=$5; shift 5
  st_set "$next" RUNNING "phase $ph"
  run_unit "codex-$next-$ph" "$user" "$net" "$secs" "$pf" -- "$P" "$ph" "$next" "$@"
  facts+="- $ph: $UNIT_STATS"$'\n'
  log "$next $ph: $UNIT_RESULT $UNIT_STATS"
}
finish() {  # state reason
  local a; a=$(st_get "$next" attempts)
  case "$1" in
    RETRY) if [ "$a" -lt "$MAX_ATTEMPTS" ]; then st_set "$next" QUEUED "retry later: $2"; else st_set "$next" FAILED "$2 (after $a attempts)"; fi ;;
    *) st_set "$next" "$1" "$2" ;;
  esac
  printf '%s' "$facts" > "$LOG_DIR/$next.facts"; publish || true; exit 0
}
why_failed() {  # phase: the reason Codex or the phase itself gave (Claude has no access to the VM's logs)
  local m=""
  [ "$1" = agent ] && m=$(as_codex cat "/srv/codex/out/$next/events.jsonl" 2>/dev/null | jq -Rr 'fromjson? | select(.type=="error" or .type=="turn.failed") | .message // .error.message // empty' 2>/dev/null | tail -1)
  [ -n "$m" ] || m=$(tail -n 2 "$LOG_DIR/codex-$next-$1.log" 2>/dev/null || true)
  clean_line <<<"$m"
}
outcome() {  # map a unit result to a state, or return 0 to continue
  case "$UNIT_RESULT" in
    success) return 0 ;;
    prod) finish RETRY "stopped to protect TAKT Cloud during $1" ;;
    cancelled) finish CANCELLED "cancelled during $1" ;;
    timeout) finish RETRY "time limit in $1" ;;
    oom) finish FAILED "memory limit in $1" ;;
    logflood) finish FAILED "output over 64 MB in $1" ;;
    *) [ "$1" = agent ] && grep -q "exit=42" <<<"$UNIT_STATS" && finish BLOCKED "Codex sandbox does not isolate commands here (no fallback)"
       [ "$1" = agent ] && grep -q "exit=40" <<<"$UNIT_STATS" && finish BLOCKED "Codex is not signed in with ChatGPT"
       finish RETRY "$1 failed: $(why_failed "$1") ($UNIT_STATS)" ;;
  esac
}
step prepare codex internet 900 "$rw_all"; outcome prepare
step tests codextest none 960 "$rw_tests" before; cp "$LOG_DIR/codex-$next-tests.log" "$LOG_DIR/$next.before" 2>/dev/null || true
as_codex tee "/srv/codex/out/$next/tests-before.txt" >/dev/null < "$LOG_DIR/$next.before" || true
: > "$LOG_DIR/codex-$next-tests.log"
t0=$(date +%s)
step agent codex internet $(( TASK_MINUTES * 60 + 300 )) "$rw_agent"; outcome agent
agent_min=$(( ($(date +%s) - t0) / 60 ))
step apply codex none 300 "$rw_all"; outcome apply
step tests codextest none 960 "$rw_tests" after
as_codex tee "/srv/codex/out/$next/tests-after.txt" >/dev/null < "$LOG_DIR/codex-$next-tests.log" || true
usage=$(as_codex cat "/srv/codex/out/$next/events.jsonl" 2>/dev/null | jq -rs '[.[] | select(.type=="turn.completed") | .usage] |
  if length==0 then "n/a" else "input \(map(.input_tokens // 0)|add), cached \(map(.cached_input_tokens // 0)|add), output \(map(.output_tokens // 0)|add)" end' 2>/dev/null || echo n/a)
{ printf '%s' "$facts"; echo "- Codex CLI: $(/usr/local/bin/codex --version 2>/dev/null); работа агента: $agent_min мин; токены подписки ChatGPT: $usage"
  echo "- Песочница: systemd (пользователь codex, без production, без 127.0.0.1/IMDS/WireServer) + встроенная песочница Codex (проверена перед запуском)"
  echo "- Тесты: пользователь codextest, без сети, без доступа ко входу Codex"; } | as_codex tee "/srv/codex/out/$next/facts.txt" >/dev/null
step commit codex none 300 "$rw_all"; outcome commit

# ---- 5. publish: the bundle is copied out AS codex, verified as data, pushed only as codex/<id> ----
B=$(mktemp); as_codex cat "/srv/codex/out/$next/result.bundle" > "$B" 2>/dev/null || finish FAILED "no result bundle"
[ "$(stat -c %s "$B")" -lt $((30 * 1024 * 1024)) ] || finish BLOCKED "result over 30 MB"
gitm bundle verify -q "$B" >/dev/null 2>&1 || finish BLOCKED "bundle does not verify"
gitm fetch -q "$B" "+refs/heads/codex/$id:refs/incoming/$next" || finish BLOCKED "bundle has no codex/$id"
gitm merge-base --is-ancestor "$base_sha" "refs/incoming/$next" || finish BLOCKED "result is not built on $base_sha"
changed=$(gitm diff --name-only "$base_sha" "refs/incoming/$next")
if grep -qE '^\.github/' <<<"$changed"; then finish BLOCKED "result touches .github/ (refused)"; fi
prot=$(grep -E '^(app/server/deploy/|app/server/agents/|\.github/|AGENTS\.md$|CLAUDE\.md$)' <<<"$changed" || true)
export_ssh write
gitm push -q "$RESULTS_SSH" "refs/incoming/$next:refs/heads/codex/$id" || finish FAILED "push to results codex/$id refused"
sev=$(gitm show "refs/incoming/$next:docs/agents/reports/codex-$next.json" 2>/dev/null | jq -c '[.findings[].severity] | group_by(.) | map({(.[0]): length}) | add // {}' 2>/dev/null || echo '{}')
note="pushed $(gitm rev-parse --short "refs/incoming/$next")"; [ -n "$prot" ] && note+="; touches protected paths (needs the owner): $(tr '\n' ' ' <<<"$prot")"
printf '%s' "$facts" > "$LOG_DIR/$next.facts"
st_set "$next" REVIEW_REQUIRED "$note" "| .findings=$sev | .agent_minutes=$agent_min | .finished=\"$(now)\" | .usage=\"$usage\""
publish || true
rm -f "$rw_all" "$rw_tests" "$rw_agent" "$B"
