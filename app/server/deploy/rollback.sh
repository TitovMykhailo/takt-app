#!/bin/bash
# Goes back to the previous release (code only; the database stays as it is).
set -euo pipefail
ROOT=/opt/takt
cur=$(readlink -f "$ROOT/current")
prev=$(ls -1dt "$ROOT"/releases/*/ | sed 's#/$##' | grep -vx "$cur" | head -1)
[ -n "$prev" ] || { echo "no previous release"; exit 1; }
ln -sfn "$prev" "$ROOT/current.new" && mv -T "$ROOT/current.new" "$ROOT/current"
systemctl restart takt
sleep 3
curl -fsS -m 5 http://127.0.0.1:8080/ready && echo && echo "rolled back to $(basename "$prev")"
basename "$prev" > /var/lib/takt/deployed_ref
