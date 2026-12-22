#!/bin/bash
# Encrypted online backup of the database: a consistent copy (sqlite .backup), checked, compressed, AES-256 with a
# key that lives only on the server (and in the owner's safe place), kept 14 days.
set -euo pipefail
DB=/var/lib/takt/takt.db
DIR=/var/backups/takt
KEY=/etc/takt/backup.key
KEEP_DAYS="${TAKT_BACKUP_KEEP_DAYS:-14}"
umask 077
[ -f "$DB" ] || { echo "no database yet"; exit 0; }
stamp=$(date -u +%Y%m%dT%H%M%SZ)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
sqlite3 "$DB" ".backup '$tmp/takt.db'"
[ "$(sqlite3 "$tmp/takt.db" 'PRAGMA integrity_check;')" = "ok" ] || { echo "integrity check failed"; exit 1; }
out="$DIR/takt-$stamp.db.gz.enc"
gzip -9 -c "$tmp/takt.db" | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass "file:$KEY" -out "$out.part"
mv "$out.part" "$out"
# The service may hand the encrypted file to the administrator (/admin/backup/latest), never the key.
chgrp takt "$out" 2>/dev/null && chmod 640 "$out" || true
chgrp takt "$DIR" 2>/dev/null && chmod 750 "$DIR" || true
sha256sum "$out" | awk '{print $1}' > "$out.sha256"
# Old ones go; the newest 3 always stay, whatever their age.
ls -1t "$DIR"/takt-*.db.gz.enc | tail -n +4 | while read -r f; do
  if [ -n "$(find "$f" -mtime +"$KEEP_DAYS")" ]; then rm -f "$f" "$f.sha256"; fi
done
size=$(stat -c %s "$out")
printf '{"file":"%s","bytes":%s,"at":"%s","restore_test":null}\n' "$(basename "$out")" "$size" "$(date -u +%FT%TZ)" > "$DIR/last-backup.json"
chmod 644 "$DIR/last-backup.json"
echo "backup $out ($size bytes)"
