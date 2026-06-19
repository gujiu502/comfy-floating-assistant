#!/usr/bin/env bash
set -Eeuo pipefail

# shellcheck source=common.sh
source "$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/common.sh"

require_command docker
require_command tar
require_command gzip
require_command sha256sum
load_env
acquire_deploy_lock

pdf_dir="$(resolve_deploy_path "${PDF_DATA_DIR:-./data/pdfs}")"
db_dir="$(resolve_deploy_path "${DB_DATA_DIR:-./data/db}")"
backup_dir="$(resolve_deploy_path "${BACKUP_DIR:-./backups}")"
retention_days="${BACKUP_RETENTION_DAYS:-14}"

[[ "$retention_days" =~ ^[0-9]+$ ]] || die "BACKUP_RETENTION_DAYS must be a non-negative integer"
[[ -d "$pdf_dir" ]] || die "PDF data directory not found: $pdf_dir"
[[ -d "$db_dir" ]] || die "database directory not found: $db_dir"
install -d -m 0700 "$backup_dir"

timestamp="$(date -u +%Y%m%dT%H%M%SZ)"
archive="$backup_dir/adapp-$timestamp.tar.gz"
temporary_tar="$backup_dir/.adapp-$timestamp.tar"
server_was_running=false

cleanup() {
  rm -f "$temporary_tar" "$temporary_tar.gz"
  if [[ "$server_was_running" == true ]]; then
    compose start server >/dev/null
  fi
}
trap cleanup EXIT INT TERM

if compose ps --status running --services | grep -qx server; then
  server_was_running=true
  compose stop -t 30 server
fi

tar --format=posix \
  --transform='s|^\.$|pdfs|;s|^\./|pdfs/|' \
  -cf "$temporary_tar" -C "$pdf_dir" .
tar --format=posix \
  --transform='s|^\.$|database|;s|^\./|database/|' \
  -rf "$temporary_tar" -C "$db_dir" .
gzip -9 "$temporary_tar"
mv "$temporary_tar.gz" "$archive"
sha256sum "$archive" >"$archive.sha256"

if [[ "$server_was_running" == true ]]; then
  compose start server >/dev/null
  server_was_running=false
  wait_for_health
fi

find "$backup_dir" -type f \
  \( -name 'adapp-*.tar.gz' -o -name 'adapp-*.tar.gz.sha256' \) \
  -mtime "+$retention_days" -delete

trap - EXIT INT TERM
printf 'Backup created: %s\n' "$archive"
