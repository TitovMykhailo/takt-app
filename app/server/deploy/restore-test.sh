#!/bin/bash
# Restores the newest (or the given) backup into a throwaway database and checks it. The live database is not touched.
set -euo pipefail
DIR=/var/backups/takt
KEY=/etc/takt/backup.key
f="${1:-$(ls -1t "$DIR"/takt-*.db.gz.enc | head -1)}"
[ -f "$f" ] || { echo "no backup"; exit 1; }
[ "$(sha256sum "$f" | awk '{print $1}')" = "$(cat "$f.sha256")" ] || { echo "checksum mismatch: $f"; exit 1; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$KEY" -in "$f" | gunzip > "$tmp/restored.db"
[ "$(sqlite3 "$tmp/restored.db" 'PRAGMA integrity_check;')" = "ok" ] || { echo "restored copy is damaged"; exit 1; }
users=$(sqlite3 "$tmp/restored.db" 'SELECT COUNT(*) FROM users;')
files=$(sqlite3 "$tmp/restored.db" 'SELECT COUNT(*) FROM files;')
echo "restore ok: $(basename "$f") users=$users files=$files"
python3 - "$DIR/last-backup.json" "$(basename "$f")" "$users" "$files" <<'PY'
import json, sys, time
p, name, users, files = sys.argv[1:]
try:
    d = json.load(open(p))
except Exception:
    d = {}
d["restore_test"] = {"file": name, "ok": True, "users": int(users), "files": int(files), "at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())}
json.dump(d, open(p, "w"))
PY
