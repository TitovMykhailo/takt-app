#!/bin/bash
# Deploys the commit named in the mirror's `deploy` branch (file DEPLOY_REF), and only when it changed.
# Nothing reaches the server by being pushed to main: a release is promoted on purpose, after its tests passed.
set -euo pipefail
URL="${TAKT_DEPLOY_URL:-https://raw.githubusercontent.com/TitovMykhailo/takt-app/deploy/DEPLOY_REF}"
want=$(curl -fsS -m 20 "$URL" | tr -d '[:space:]') || exit 0
[[ "$want" =~ ^[0-9a-f]{40}$ ]] || exit 0
have=$(cat /var/lib/takt/deployed_ref 2>/dev/null || true)
[ "$want" = "$have" ] && exit 0
# A release that failed is not tried again every 5 minutes.
if grep -q "\"ref\":\"$want\",\"state\":\"\(failed\|rolled_back\)\"" /var/lib/takt/deploy.json 2>/dev/null; then exit 0; fi
exec /usr/local/lib/takt/update.sh "$want"
