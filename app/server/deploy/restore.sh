#!/bin/bash
# Puts a backup back as the live database: after a broken update, or on a new machine after the old one was lost
# (see BACKUP.md). Run as root:  restore.sh /path/takt-YYYYMMDDTHHMMSSZ.db.gz.enc
# The current database is kept next to it (takt.db.before-restore-<time>), never deleted.
set -euo pipefail
FILE="${1:?usage: restore.sh <backup .db.gz.enc>}"
DB="${TAKT_DB:-/var/lib/takt/takt.db}"
KEY="${TAKT_BACKUP_KEY:-/etc/takt/backup.key}"
SERVICE="${TAKT_SERVICE:-takt}"
[ -f "$KEY" ] || { echo "no key at $KEY: copy backup.key from your safe place first"; exit 2; }
if [ -f "$FILE.sha256" ]; then
  [ "$(sha256sum "$FILE" | awk '{print $1}')" = "$(cat "$FILE.sha256")" ] || { echo "checksum does not match: the file is damaged"; exit 1; }
fi
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$KEY" -in "$FILE" | gunzip > "$tmp/takt.db" || { echo "cannot decrypt: wrong key or damaged file"; exit 1; }
[ "$(sqlite3 "$tmp/takt.db" 'PRAGMA integrity_check;')" = "ok" ] || { echo "the restored database is damaged"; exit 1; }
echo "backup holds: users=$(sqlite3 "$tmp/takt.db" 'SELECT COUNT(*) FROM users') files=$(sqlite3 "$tmp/takt.db" 'SELECT COUNT(*) FROM files')"
[ "$SERVICE" != none ] && systemctl stop "$SERVICE"
stamp=$(date -u +%Y%m%dT%H%M%SZ)
if [ -f "$DB" ]; then
  mv "$DB" "$DB.before-restore-$stamp"
  # The old database's journal travels with it: it may hold its newest writes.
  for x in wal shm; do if [ -f "$DB-$x" ]; then mv "$DB-$x" "$DB.before-restore-$stamp-$x"; fi; done
fi
install -m 640 "$tmp/takt.db" "$DB"
id takt >/dev/null 2>&1 && chown takt:takt "$DB"
if [ "$SERVICE" != none ]; then
  systemctl start "$SERVICE"
  for _ in $(seq 1 30); do curl -fsS -m 2 http://127.0.0.1:8080/ready >/dev/null 2>&1 && { echo "restored and running"; exit 0; }; sleep 1; done
  echo "restored, but the server does not answer: journalctl -u $SERVICE"; exit 1
fi
echo "restored"
