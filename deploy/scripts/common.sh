#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
DEPLOY_DIR="$(cd -- "$SCRIPT_DIR/.." && pwd)"
PROJECT_ROOT="$(cd -- "$DEPLOY_DIR/.." && pwd)"
ENV_FILE="$DEPLOY_DIR/.env"
COMPOSE_FILE="$DEPLOY_DIR/docker-compose.yml"

die() {
  printf 'ERROR: %s\n' "$*" >&2
  exit 1
}

require_command() {
  command -v "$1" >/dev/null 2>&1 || die "required command not found: $1"
}

ensure_env_file() {
  [[ -f "$ENV_FILE" ]] || die "missing $ENV_FILE; copy .env.example and set secrets first"
}

load_env() {
  ensure_env_file
  set -a
  # shellcheck disable=SC1090
  source "$ENV_FILE"
  set +a
}

acquire_deploy_lock() {
  local lock_file="${ADAPP_LOCK_FILE:-/run/lock/adapp-deployment.lock}"
  require_command flock
  exec 9>"$lock_file"
  flock -n 9 || die "another deployment, update, or backup is already running"
}

resolve_deploy_path() {
  case "$1" in
    /*) printf '%s\n' "$1" ;;
    *) printf '%s/%s\n' "$DEPLOY_DIR" "${1#./}" ;;
  esac
}

compose() {
  docker compose \
    --project-directory "$DEPLOY_DIR" \
    --env-file "$ENV_FILE" \
    -f "$COMPOSE_FILE" "$@"
}

prepare_data_directories() {
  local pdf_dir db_dir
  pdf_dir="$(resolve_deploy_path "${PDF_DATA_DIR:-./data/pdfs}")"
  db_dir="$(resolve_deploy_path "${DB_DATA_DIR:-./data/db}")"

  install -d -m 0700 "$pdf_dir" "$db_dir"
  chown "${APP_UID:-1000}:${APP_GID:-1000}" "$pdf_dir" "$db_dir"
}

harden_project_permissions() {
  local pdf_dir db_dir
  pdf_dir="$(resolve_deploy_path "${PDF_DATA_DIR:-./data/pdfs}")"
  db_dir="$(resolve_deploy_path "${DB_DATA_DIR:-./data/db}")"

  chown -R "${APP_UID:-1000}:${APP_GID:-1000}" "$PROJECT_ROOT"
  find "$PROJECT_ROOT" -type d -exec chmod 0755 {} +
  find "$PROJECT_ROOT" -type f -exec chmod 0644 {} +
  chmod 0755 "$DEPLOY_DIR"/scripts/*.sh
  chmod 0600 "$ENV_FILE"
  if [[ -d "$pdf_dir" ]]; then
    find "$pdf_dir" -type d -exec chmod 0700 {} +
    find "$pdf_dir" -type f -exec chmod 0600 {} +
  fi
  if [[ -d "$db_dir" ]]; then
    find "$db_dir" -type d -exec chmod 0700 {} +
    find "$db_dir" -type f -exec chmod 0600 {} +
  fi
  [[ -d "$DEPLOY_DIR/backups" ]] && chmod 0700 "$DEPLOY_DIR/backups"
}

wait_for_health() {
  local url="${HEALTHCHECK_URL:-http://127.0.0.1:${APP_PORT:-18080}/api/v1/health}"
  local attempts="${HEALTHCHECK_ATTEMPTS:-30}"
  local delay="${HEALTHCHECK_DELAY_SECONDS:-2}"

  for ((i = 1; i <= attempts; i++)); do
    if curl --fail --silent --show-error --max-time 5 "$url" >/dev/null; then
      printf 'Application is healthy: %s\n' "$url"
      return 0
    fi
    sleep "$delay"
  done

  compose logs --tail=100 server >&2 || true
  die "application health check failed: $url"
}
