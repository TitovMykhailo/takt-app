#!/bin/bash
# Goes back to the previous release (code only; the database stays as it is).
set -euo pipefail
ROOT=/opt/takt
cur=$(readlink -f "$ROOT/current")
# Only a release that once ran (listed by update.sh), never a half-built or failed one.
prev=$(tac "$ROOT/good" 2>/dev/null | grep -vx "$cur" | while read -r d; do [ -d "$d" ] && { echo "$d"; break; }; done)
[ -n "$prev" ] || { echo "no previous release"; exit 1; }
ln -sfn "$prev" "$ROOT/current.new" && mv -T "$ROOT/current.new" "$ROOT/current"
systemctl restart takt
sleep 3
curl -fsS -m 5 http://127.0.0.1:8080/ready && echo && echo "rolled back to $(basename "$prev")"
basename "$prev" > /var/lib/takt/deployed_ref
