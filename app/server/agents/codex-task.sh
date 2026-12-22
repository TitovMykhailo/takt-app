#!/bin/bash
# Runs as the unprivileged `codex` user inside the runner's systemd sandbox. One task: prepare a worktree,
# run `codex exec`, run the backend tests itself (not trusting Codex's word), commit, and bundle the result.
set -euo pipefail
NAME=$1
TASK=/srv/codex/inbox/$NAME.md
OUT=/srv/codex/out/$NAME
mkdir -p "$OUT"
unset OPENAI_API_KEY CODEX_API_KEY  # never the paid API: only the ChatGPT sign-in
field() { sed -n "1,/^---\$/p" "$TASK" | sed -n "s/^$1: *//p" | head -1; }
id=$(field id); round=$(field round); mode=$(field mode); base=$(field base)
body=$(sed '1,/^---$/d' "$TASK")
started=$(date +%s)

if ! grep -qi chatgpt <<<"$(codex login status 2>&1)"; then echo "codex is not signed in with ChatGPT"; exit 3; fi

# The repository: codex's own clone of the root-owned mirror (no GitHub credentials here).
REPO=/srv/codex/repo
[ -d "$REPO/.git" ] || git clone -q /var/lib/codex-runner/takt.git "$REPO"
git -C "$REPO" fetch -q --prune origin
WT=/srv/codex/wt/$NAME
# One working directory per task at a time: earlier rounds release the branch codex/<id>.
for w in /srv/codex/wt/"$id"-r*; do [ -e "$w" ] && { git -C "$REPO" worktree remove --force "$w" 2>/dev/null || rm -rf "$w"; }; done
git -C "$REPO" worktree prune
git -C "$REPO" worktree add -q -B "codex/$id" "$WT" "origin/$base"

# Backend tests are run here, before and after, by this script.
VENV=/srv/codex/venv
REQ=$WT/app/server/requirements-dev.txt
if [ ! -x "$VENV/bin/python" ] || ! cmp -s "$REQ" "$VENV/.req"; then
  rm -rf "$VENV"; python3 -m venv "$VENV"
  (cd "$WT/app/server" && "$VENV/bin/pip" install -q -r requirements-dev.txt) && cp "$REQ" "$VENV/.req"
fi
tests() { (cd "$WT/app/server" && timeout 600 "$VENV/bin/python" -m pytest -q -p no:cacheprovider 2>&1 | tail -15); }
tests > "$OUT/tests-before.txt" || true

# Codex's own sandbox (workspace-write, no network for its commands) if the kernel allows it here;
# otherwise the systemd sandbox around this script is the boundary, and the report says so.
if codex sandbox -C "$WT" -- true >/dev/null 2>&1; then
  SANDBOX=(--sandbox workspace-write); SANDBOX_NOTE="codex workspace-write inside the systemd sandbox"
else
  SANDBOX=(--dangerously-bypass-approvals-and-sandbox); SANDBOX_NOTE="systemd sandbox only (codex's own sandbox is unavailable on this kernel)"
fi

REPORT_REL=docs/agents/reports/codex-$NAME.md
case "$mode" in
  audit)  what="Do an independent audit. Change code only for clear, confirmed bugs with a test that proves each one; everything else goes into the report." ;;
  fix)    what="Implement the fix or feature described below, with tests." ;;
  review) what="Review the changes described below (git log/diff against the named commits) as an independent reviewer. Do not rewrite the author's work; fix only confirmed bugs, each with a test." ;;
esac
cat > "$OUT/prompt.md" <<EOF
You are Codex, the second developer and independent auditor of TAKT. Read AGENTS.md and docs/agents/*.md first.
Task $id, round $round of at most 3, mode: $mode. $what

Rules: work only in this directory; never touch .github/; never write secrets; do not contact the production server
or 127.0.0.1 services; do not invent results - label anything you did not run as unverified.
Backend tests: (cd app/server && $VENV/bin/python -m pytest -q)

Write your report in Russian to $REPORT_REL with these sections: Итог (2-3 sentences), Находки (numbered; for each:
severity critical/high/medium/low, file:line, what happens, how you verified it, suggested fix), Изменения (what you
changed and why), Тесты (what you ran and the result), Не проверено.

Task:
$body
EOF

set +e
timeout $(( ${TASK_MINUTES:-45} * 60 )) codex exec "${SANDBOX[@]}" -C "$WT" --color never --json \
  -o "$OUT/last-message.md" - < "$OUT/prompt.md" > "$OUT/events.jsonl" 2> "$OUT/codex-stderr.txt"
crc=$?
set -e
tests > "$OUT/tests-after.txt" || true

cd "$WT"
git checkout -q -- .github 2>/dev/null || true; git clean -fdq -- .github   # CI files are never Codex's to change (new ones too)
mkdir -p "$(dirname "$REPORT_REL")"
[ -s "$REPORT_REL" ] || { echo "# Codex $NAME"; echo; cat "$OUT/last-message.md" 2>/dev/null || echo "(no final message)"; } > "$REPORT_REL"
usage=$(jq -rs '[.[] | select(.type=="turn.completed") | .usage] | if length==0 then "n/a" else
  "input \(map(.input_tokens // 0) | add), cached \(map(.cached_input_tokens // 0) | add), output \(map(.output_tokens // 0) | add)" end' \
  "$OUT/events.jsonl" 2>/dev/null || echo n/a)
{
  echo; echo "---"; echo "## Факты раннера (записаны скриптом, не Codex)"
  echo "- Codex CLI: $(codex --version 2>/dev/null), код выхода $crc, время $(( ($(date +%s) - started) / 60 )) мин"
  echo "- Песочница: $SANDBOX_NOTE"
  echo "- Токены (подписка ChatGPT, не API): $usage"
  echo "- Изменённые файлы: $(git status --porcelain | grep -v " $REPORT_REL\$" | wc -l)"
  echo; echo "Тесты сервера до:"; echo '```'; cat "$OUT/tests-before.txt"; echo '```'
  echo "Тесты сервера после:"; echo '```'; cat "$OUT/tests-after.txt"; echo '```'
} >> "$REPORT_REL"
git add -A
git commit -q -m "Codex $NAME ($mode): $(head -c 60 <<<"$body" | tr '\n' ' ')" -m "Task $id round $round, run by the TAKT VM Codex runner."
git bundle create -q "$OUT/result.bundle" "origin/$base..codex/$id"
cd /srv/codex && git -C "$REPO" worktree remove --force "$WT"
echo "done $NAME rc=$crc"
