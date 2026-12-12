#!/bin/sh
# Restores a backup made by backup.sh. STOP THE BACKEND FIRST: this replaces the database contents.
#   docker compose -f docker-compose.yml -f docker-compose.prod.yml stop backend
#   docker compose -f docker-compose.yml -f docker-compose.prod.yml run --rm --entrypoint restore.sh backup <stamp>
# then start the backend again. <stamp> is the date-time prefix of the files, e.g. 20261212-020000.
set -eu
stamp="${1:?usage: restore.sh <stamp>}"
: "${BACKUP_PASSPHRASE:?BACKUP_PASSPHRASE is required}"
db="/backups/${stamp}-db.dump.enc"
files="/backups/${stamp}-files.tar.gz.enc"
[ -f "$db" ] || { echo "No such backup: $db" >&2; exit 1; }
echo "[restore] database from $db"
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass env:BACKUP_PASSPHRASE -in "$db" \
  | pg_restore --clean --if-exists --no-owner --dbname="$PGDATABASE"
if [ -f "$files" ] && [ -w /uploads ]; then
  echo "[restore] uploaded files from $files"
  openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass env:BACKUP_PASSPHRASE -in "$files" | tar -C /uploads -xzf -
elif [ -f "$files" ]; then
  echo "[restore] files backup found but /uploads is read-only here; to restore files run with: -v <uploads volume>:/uploads"
fi
echo "[restore] done"
