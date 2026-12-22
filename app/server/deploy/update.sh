#!/bin/bash
# Installs the release at commit $1 of the public mirror next to the running one, checks it on a spare port,
# backs up the database, switches, and goes back by itself if the new one does not answer.
# Data (/var/lib/takt), settings (/etc/takt) and backups are never touched by an update.
set -euo pipefail
REF="${1:?usage: update.sh <40-char commit>}"
[[ "$REF" =~ ^[0-9a-f]{40}$ ]] || { echo "not a full commit id: $REF"; exit 2; }
REPO_URL="${TAKT_REPO_URL:-https://github.com/TitovMykhailo/takt-app.git}"
ROOT=/opt/takt
REL="$ROOT/releases/$REF"
log() { echo "[$(date -u +%FT%TZ)] $*"; }
status() { printf '{"ref":"%s","state":"%s","at":"%s","note":"%s"}\n' "$REF" "$1" "$(date -u +%FT%TZ)" "${2:-}" > /var/lib/takt/deploy.json; chown takt:takt /var/lib/takt/deploy.json; }

exec 9>/run/takt-update.lock
flock -n 9 || { log "another update is running"; exit 0; }

if [ ! -d "$ROOT/repo/.git" ]; then
  git clone --quiet --no-checkout --filter=blob:none "$REPO_URL" "$ROOT/repo"
fi
git -C "$ROOT/repo" fetch --quiet origin "$REF" || git -C "$ROOT/repo" fetch --quiet origin
git -C "$ROOT/repo" cat-file -e "$REF^{commit}"

if [ ! -x "$REL/venv/bin/python" ]; then
  log "building $REF"
  rm -rf "$REL.tmp" "$REL" && mkdir -p "$REL.tmp"
  git -C "$ROOT/repo" archive "$REF" app/server | tar -x -C "$REL.tmp"
  # The venv records its own path, so it is made where it will live; a failed build leaves no half release.
  mv "$REL.tmp" "$REL"
  python3 -m venv "$REL/venv" && "$REL/venv/bin/pip" install --quiet --no-cache-dir --disable-pip-version-check --require-hashes -r "$REL/app/server/requirements.lock" \
    || { rm -rf "$REL"; status failed "build"; exit 1; }
fi
# The web app, built and checked before it was promoted, lives next to DEPLOY_REF in the deploy branch.
if git -C "$ROOT/repo" fetch --quiet origin deploy 2>/dev/null && git -C "$ROOT/repo" cat-file -e FETCH_HEAD:web 2>/dev/null; then
  rm -rf "$REL/web.tmp" && mkdir -p "$REL/web.tmp"
  git -C "$ROOT/repo" archive FETCH_HEAD web | tar -x -C "$REL/web.tmp" && rm -rf "$REL/web" && mv "$REL/web.tmp/web" "$REL/web" && rm -rf "$REL/web.tmp"
fi

log "smoke test on a spare port with an empty database"
SMOKE=$(mktemp -d)
chown takt:takt "$SMOKE"
( cd "$REL/app/server" && sudo -u takt env TAKT_DATA_DIR="$SMOKE" TAKT_PORT=8091 TAKT_SECRET="$(openssl rand -hex 32)" "$REL/venv/bin/python" -m takt_server.main >/dev/null 2>&1 & echo $! > "$SMOKE/pid" )
ok=0
for _ in $(seq 1 30); do
  if curl -fsS -m 2 http://127.0.0.1:8091/ready >/dev/null 2>&1; then ok=1; break; fi
  sleep 1
done
if [ "$ok" = 1 ]; then
  # A real round: an account, a file written and read back.
  TOK=$(curl -fsS -m 5 -X POST -H 'Content-Type: application/json' -d '{"name":"smoke","platform":"server"}' http://127.0.0.1:8091/api/v1/auth/device | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])') || ok=0
  [ "$ok" = 1 ] && curl -fsS -m 5 -X PUT -H "Authorization: Bearer $TOK" -H 'If-Match: 0' --data-binary '{}' http://127.0.0.1:8091/api/v1/files/calendar.json >/dev/null || ok=0
fi
pkill -P "$(cat "$SMOKE/pid")" 2>/dev/null || true; kill "$(cat "$SMOKE/pid")" 2>/dev/null || true
sleep 1; rm -rf "$SMOKE"
if [ "$ok" != 1 ]; then status failed "smoke test"; log "smoke test failed; nothing changed"; exit 1; fi

PREV=$(readlink -f "$ROOT/current" 2>/dev/null || true)
if [ -n "$PREV" ] && [ -f /var/lib/takt/takt.db ]; then
  log "backup before switching"
  /usr/local/lib/takt/backup.sh || { status failed "backup"; log "backup failed; not switching"; exit 1; }
  # A backup that does not open is no backup: open it in a throwaway copy before switching.
  /usr/local/lib/takt/restore-test.sh || { status failed "restore test"; log "the backup does not restore; not switching"; exit 1; }
fi
# The release running now has worked: on the first deploy with this list, it seeds it.
[ -f "$ROOT/good" ] || { [ -n "$PREV" ] && echo "$PREV" > "$ROOT/good"; } || true
# The service unit goes in before the restart, so a release that needs a changed unit starts with it.
UNIT_CHANGED=0
if ! cmp -s "$REL/app/server/deploy/takt.service" /etc/systemd/system/takt.service; then
  cp /etc/systemd/system/takt.service /etc/systemd/system/takt.service.prev 2>/dev/null || true
  install -m 644 "$REL/app/server/deploy/takt.service" /etc/systemd/system/; systemctl daemon-reload; UNIT_CHANGED=1
fi
ln -sfn "$REL" "$ROOT/current.new" && mv -T "$ROOT/current.new" "$ROOT/current"
systemctl restart takt
ok=0
for _ in $(seq 1 30); do
  if curl -fsS -m 2 http://127.0.0.1:8080/ready >/dev/null 2>&1; then ok=1; break; fi
  sleep 1
done
if [ "$ok" != 1 ]; then
  log "new release does not answer; going back"
  if [ "$UNIT_CHANGED" = 1 ] && [ -f /etc/systemd/system/takt.service.prev ]; then mv /etc/systemd/system/takt.service.prev /etc/systemd/system/takt.service; systemctl daemon-reload; fi
  if [ -n "$PREV" ]; then ln -sfn "$PREV" "$ROOT/current.new" && mv -T "$ROOT/current.new" "$ROOT/current"; systemctl restart takt; fi
  status rolled_back "did not answer"
  exit 1
fi
# The scripts that timers run are copied out of the release, so a running script is never replaced under itself.
install -d /usr/local/lib/takt
install -m 755 "$REL"/app/server/deploy/*.sh /usr/local/lib/takt/
# Units and the HTTPS front follow the release; Caddy is reloaded only with a configuration it accepts.
changed=0
for u in takt.service takt-backup.service takt-backup.timer takt-deploy.service takt-deploy.timer; do
  if ! cmp -s "$REL/app/server/deploy/$u" "/etc/systemd/system/$u"; then install -m 644 "$REL/app/server/deploy/$u" /etc/systemd/system/; changed=1; fi
done
[ "$changed" = 1 ] && systemctl daemon-reload
DOMAIN=$(cat /etc/takt/domain 2>/dev/null || awk '/^[a-z0-9.-]+\.[a-z]+ *\{/{print $1; exit}' /etc/caddy/Caddyfile)
if [ -n "$DOMAIN" ]; then
  echo "$DOMAIN" > /etc/takt/domain
  sed "s/{\$TAKT_DOMAIN}/$DOMAIN/" "$REL/app/server/deploy/Caddyfile" > /etc/caddy/Caddyfile.new
  if ! cmp -s /etc/caddy/Caddyfile.new /etc/caddy/Caddyfile; then
    if caddy validate --config /etc/caddy/Caddyfile.new --adapter caddyfile >/dev/null 2>&1; then
      cp /etc/caddy/Caddyfile /etc/caddy/Caddyfile.prev; mv /etc/caddy/Caddyfile.new /etc/caddy/Caddyfile; systemctl reload caddy || systemctl restart caddy
    else
      log "new Caddyfile rejected by caddy validate; keeping the old one"; rm -f /etc/caddy/Caddyfile.new
    fi
  else rm -f /etc/caddy/Caddyfile.new; fi
fi
echo "$REF" > /var/lib/takt/deployed_ref
status deployed
# Releases that answered after a switch, newest last: rollback goes only to one of these.
echo "$REL" >> "$ROOT/good"
tail -n 5 "$ROOT/good" > "$ROOT/good.new" && mv "$ROOT/good.new" "$ROOT/good"
# Keep the current release and the last 3 good ones; a failed build is never what is kept for rollback.
for d in "$ROOT"/releases/*/; do
  d=${d%/}
  [ "$d" = "$(readlink -f "$ROOT/current")" ] && continue
  tail -n 3 "$ROOT/good" | grep -qx "$d" || rm -rf "$d"
done
log "deployed $REF"
