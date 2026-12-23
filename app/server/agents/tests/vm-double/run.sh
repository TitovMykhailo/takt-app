#!/bin/bash
# Runs the real runner scripts against a container that imitates the VM (see provision.sh). Needs root docker; about a minute.
#   app/server/agents/tests/vm-double/run.sh
# Never run it on the TAKT VM.
set -euo pipefail
[ ! -e /etc/codex-runner ] || { echo "this looks like the VM: refusing"; exit 1; }
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(git -C "$HERE" rev-parse --show-toplevel); N=takt-vm-double-$$
docker build -q --network host --build-arg http_proxy="${http_proxy:-${HTTP_PROXY:-}}" -t takt-vm-double "$HERE" >/dev/null
trap 'docker rm -f $N >/dev/null 2>&1' EXIT
docker run -d --name "$N" --privileged --cgroupns=private --network host --tmpfs /run:exec --tmpfs /run/lock \
  -v "$HERE/../..:/src:ro" -v "$ROOT:/takt:ro" -e http_proxy="${http_proxy:-}" takt-vm-double >/dev/null
sleep 4   # let it boot: systemd cleans /tmp at the start
# Behind a proxy with its own CA: EXTRA_CA=/path/to/ca.crt (added to the container's trust store; TLS checks stay on).
if [ -n "${EXTRA_CA:-}" ]; then docker cp -q "$EXTRA_CA" "$N:/usr/local/share/ca-certificates/extra.crt"; docker exec "$N" update-ca-certificates >/dev/null 2>&1; fi
vm() { docker exec "$N" bash -c "$1"; }
fails=0
check() { if vm "$2" >/dev/null 2>&1; then echo "PASS  $1"; else echo "FAIL  $1"; fails=$((fails + 1)); fi; }
vm "git config --system safe.directory '*'; bash /src/tests/vm-double/provision.sh" >/dev/null 2>&1 || { echo "provisioning failed"; exit 1; }
RUN=/usr/local/lib/codex-runner/codex-runner.sh
ST='jq -r .state /var/lib/codex-runner/state/*-r1.json'
G='git --git-dir=/home/git/takt-codex.git'
# one task of our own, on the current commit
vm "cd /tmp && git clone -q /home/git/takt.git q && cd q && git config user.name t && git config user.email t@t.invalid && git checkout -q --orphan agents/queue && git rm -rqf . && mkdir queue &&
  printf 'id: t1\nround: 1\nmode: audit\nbase: claude/vm-double\nbase_sha: %s\npriority: 1\nissue: 0\nauthor: claude\nhide: docs/agents\n---\nstub task\n' \$(git -C /takt rev-parse HEAD) > queue/t1-r1.md &&
  git add queue && git commit -qm q && git push -qf origin HEAD:agents/queue; cd /takt && git push -q /home/git/takt.git HEAD:refs/heads/claude/vm-double; chown -R git:git /home/git" >/dev/null 2>&1
vm '/usr/local/sbin/codex-activate' > /tmp/$N.selftest 2>&1 || true
grep '^FAIL' /tmp/$N.selftest | sed 's/^/  self-test: /' || true   # containers lack cgroup v2 counters and chatgpt.com
rm -f /tmp/$N.selftest
check "self-test: strict mode, keys, results repo" "grep -c '^| \(runner phase in strict mode\|two different keys\|github results write\|read key belongs to takt\|write key belongs to takt-codex only\) | PASS' /var/lib/codex-runner/selftest.md | grep -qx 5"
check "status is the first branch, no test branch left" "[ \"\$($G for-each-ref --format='%(refname:short)')\" = status ]"
vm "rm -f /etc/codex-runner/disabled; echo limit > /etc/codex-stub-mode; $RUN" || true
check "a Codex usage limit waits for a retry and says why" "[ \"\$($ST)\" = QUEUED ] && $G show status:STATUS.md | grep 'usage limit reached / try again later (<e-mail>)'"
vm "rm -f /etc/codex-stub-mode; $RUN" || true
check "task reaches REVIEW_REQUIRED" "[ \"\$($ST)\" = REVIEW_REQUIRED ]"
check "report is in codex/t1, server tests passed in the sandbox" "$G show codex/t1:docs/agents/reports/codex-t1-r1.md | grep -E '^[0-9]+ passed' && ! $G show codex/t1:docs/agents/reports/codex-t1-r1.md | grep -E '^[0-9]+ failed'"
check "audit changed nothing but the report" "[ -z \"\$($G diff --name-only \$(git -C /takt rev-parse HEAD) codex/t1 | grep -v ^docs/agents/reports/)\" ]"
vm "$RUN" || true
check "a finished task does not run again" "[ \"\$(jq -r .attempts /var/lib/codex-runner/state/t1-r1.json)\" = 2 ]"
[ "$fails" = 0 ] || vm "tail -20 /var/lib/codex-runner/runner.log"
echo "$fails failed"; [ "$fails" = 0 ]
