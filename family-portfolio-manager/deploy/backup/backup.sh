#!/bin/sh
# Encrypted backups of the database and the uploaded files (documents are already encrypted; import files are not).
# Runs once at start, then every BACKUP_INTERVAL_HOURS; deletes backups older than BACKUP_KEEP_DAYS.
# Each run writes <stamp>-db.dump.enc and <stamp>-files.tar.gz.enc (AES-256-CBC, PBKDF2, 200k iterations).
set -eu
: "${BACKUP_PASSPHRASE:?BACKUP_PASSPHRASE is required}"
INTERVAL=$(( ${BACKUP_INTERVAL_HOURS:-24} * 3600 ))
KEEP=${BACKUP_KEEP_DAYS:-30}
umask 077

run_once() {
  stamp=$(date -u +%Y%m%d-%H%M%S)
  tmp="/backups/.${stamp}.partial"
  echo "[backup] ${stamp}: database"
  pg_dump --format=custom --no-owner \
    | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass env:BACKUP_PASSPHRASE -out "${tmp}-db"
  echo "[backup] ${stamp}: uploaded files"
  tar -C /uploads -czf - . \
    | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass env:BACKUP_PASSPHRASE -out "${tmp}-files"
  mv "${tmp}-db" "/backups/${stamp}-db.dump.enc"
  mv "${tmp}-files" "/backups/${stamp}-files.tar.gz.enc"
  find /backups -maxdepth 1 -name '*.enc' -mtime "+${KEEP}" -print -delete
  echo "[backup] ${stamp}: done ($(du -sh /backups | cut -f1) in /backups)"
}

if [ "${1:-}" = "--once" ]; then run_once; exit 0; fi
while true; do
  if ! run_once; then echo "[backup] FAILED; retrying in 1 hour" >&2; sleep 3600; continue; fi
  sleep "${INTERVAL}"
done
