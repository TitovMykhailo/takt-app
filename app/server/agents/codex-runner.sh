#!/bin/bash
# Root side of the Codex runner. Each run takes at most ONE new task from the queue branch, runs Codex on it
# inside a systemd sandbox as the unprivileged `codex` user, checks what came back and pushes it as codex/<id>.
# Only root can reach the deploy key; Codex never sees it and cannot push anything itself.
set -euo pipefail
. /etc/codex-runner/runner.env
STATE=/var/lib/codex-runner/state
MIRROR=/var/lib/codex-runner/takt.git
LOG=/var/lib/codex-runner/runner.log
exec 9>/run/codex-runner.lock
flock -n 9 || { echo "another run is busy"; exit 0; }
log() { echo "$(date -u +%FT%TZ) $*" | tee -a "$LOG"; }
export GIT_SSH_COMMAND="ssh -i /etc/codex-runner/deploy_key -o IdentitiesOnly=yes -o UserKnownHostsFile=/etc/codex-runner/known_hosts -o StrictHostKeyChecking=yes -o BatchMode=yes"
g() { git --git-dir="$MIRROR" "$@"; }

[ -d "$MIRROR" ] || { git init -q --bare "$MIRROR"; g remote add origin "$REPO_SSH"; g symbolic-ref HEAD refs/heads/main; }
g fetch -q --prune origin '+refs/heads/*:refs/heads/*' || { log "fetch failed (deploy key added on GitHub?)"; exit 1; }
chmod -R o+rX "$MIRROR"   # code only; Codex clones from here (it has no GitHub credentials)

g rev-parse -q --verify "refs/heads/$QUEUE_BRANCH" >/dev/null || exit 0
next=""
for f in $(g ls-tree --name-only "$QUEUE_BRANCH" queue/ | sort); do
  n=$(basename "$f" .md)
  [[ "$n" =~ ^[a-z0-9][a-z0-9-]{0,39}-r[1-9]$ ]] || continue
  [ -e "$STATE/$n.done" ] && continue
  next=$n; break
done
[ -n "$next" ] || exit 0

today=$(date -u +%Y%m%d)
runs=$(find "$STATE" -maxdepth 1 -name "run-$today-*" | wc -l)
[ "$runs" -lt "$MAX_RUNS_PER_DAY" ] || { log "daily limit $MAX_RUNS_PER_DAY reached; $next waits for tomorrow"; exit 0; }

task=$(g show "$QUEUE_BRANCH:queue/$next.md")
field() { printf '%s\n' "$task" | sed -n "1,/^---\$/p" | sed -n "s/^$1: *//p" | head -1; }
id=$(field id); round=$(field round); mode=$(field mode); base=$(field base)
fail() { log "$next rejected: $*"; echo "$*" > "$STATE/$next.done"; exit 0; }
[ "$next" = "$id-r$round" ] || fail "file name does not match id/round"
[[ "$round" =~ ^[1-9]$ ]] && [ "$round" -le "$MAX_ROUND" ] || fail "round $round is over the limit of $MAX_ROUND"
[[ "$mode" =~ ^(audit|fix|review)$ ]] || fail "unknown mode $mode"
[[ "$base" =~ ^(claude|codex)/[A-Za-z0-9._/-]{1,100}$ ]] || fail "base must be a claude/* or codex/* branch"
[ "$round" = 1 ] || [ "$base" = "codex/$id" ] || fail "a later round continues codex/$id"
g rev-parse -q --verify "refs/heads/$base" >/dev/null || fail "no branch $base"

touch "$STATE/run-$today-$next"
log "$next: start ($mode on $base)"
install -o codex -g codex -m 640 /dev/stdin "/srv/codex/inbox/$next.md" <<<"$task"
rm -rf "/srv/codex/out/$next"
set +e
systemd-run --quiet --wait --collect --pipe --uid=codex --gid=codex -p Slice=codex.slice \
  -p RuntimeMaxSec=$(( TASK_MINUTES * 60 + 600 )) \
  -p NoNewPrivileges=yes -p ProtectSystem=strict -p ProtectHome=yes -p PrivateTmp=yes -p PrivateDevices=yes \
  -p ReadWritePaths=/srv/codex -p ProtectKernelTunables=yes -p ProtectKernelModules=yes -p ProtectControlGroups=yes \
  -p RestrictSUIDSGID=yes -p LockPersonality=yes -p CapabilityBoundingSet= \
  -p "InaccessiblePaths=-/var/lib/takt -/etc/takt -/var/backups -/etc/codex-runner -/var/lib/codex-runner/state -/opt/takt -/etc/caddy -/var/lib/caddy -/etc/ssh -/root -/var/log" \
  -p "IPAddressDeny=localhost link-local" -p "IPAddressAllow=127.0.0.53" \
  -E HOME=/srv/codex -E CODEX_HOME=/srv/codex/.codex -E PATH=/opt/node/bin:/opt/codex/bin:/usr/local/bin:/usr/bin:/bin \
  -E TASK_MINUTES="$TASK_MINUTES" \
  /usr/local/lib/codex-runner/codex-task.sh "$next" >>"$LOG" 2>&1
rc=$?
set -e
OUT=/srv/codex/out/$next
[ "$rc" = 0 ] || log "$next: task script ended with $rc"
B="$OUT/result.bundle"
if [ ! -s "$B" ]; then echo "no result (rc $rc)" > "$STATE/$next.done"; log "$next: no result"; exit 0; fi
[ "$(stat -c %s "$B")" -lt $((30 * 1024 * 1024)) ] || fail "result over 30 MB"
# A bundle is plain data: fetching it runs nothing from the codex user's side.
g bundle verify -q "$B" >/dev/null 2>&1 || fail "bundle does not verify"
g fetch -q "$B" "+refs/heads/codex/$id:refs/incoming/$next" || fail "bundle has no codex/$id"
g merge-base --is-ancestor "refs/heads/$base" "refs/incoming/$next" || fail "result does not build on $base"
changed=$(g diff --name-only "refs/heads/$base" "refs/incoming/$next")
if grep -qE '^\.github/' <<<"$changed"; then fail "result touches .github/ (CI) - refused"; fi
# Only ever codex/<id>; a later round must be a fast-forward of the earlier one (no force push).
g push -q origin "refs/incoming/$next:refs/heads/codex/$id" || fail "push to codex/$id refused"
echo "pushed $(g rev-parse --short "refs/incoming/$next") rc=$rc" > "$STATE/$next.done"
log "$next: pushed codex/$id"
