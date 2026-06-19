#!/usr/bin/env bash
set -Eeuo pipefail

# shellcheck source=common.sh
source "$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/common.sh"

[[ "${EUID:-$(id -u)}" -eq 0 ]] || die "run this installer as root"
[[ "$(readlink -f "$PROJECT_ROOT")" == "/opt/adapp" ]] \
  || die "place the complete project at /opt/adapp before running this installer"

require_command docker
require_command nginx
require_command systemctl
docker compose version >/dev/null

if [[ ! -f "$ENV_FILE" ]]; then
  install -m 0600 "$DEPLOY_DIR/.env.example" "$ENV_FILE"
  die "created $ENV_FILE; set ADMIN_PASSWORD, APP_CLIENT_TOKEN, APP_UPLOAD_TOKEN, and JWT_SECRET, then run this installer again"
fi

grep -q '^ADMIN_PASSWORD=replace-' "$ENV_FILE" \
  && die "replace ADMIN_PASSWORD in $ENV_FILE"
grep -q '^APP_CLIENT_TOKEN=replace-' "$ENV_FILE" \
  && die "replace APP_CLIENT_TOKEN in $ENV_FILE"
grep -q '^APP_UPLOAD_TOKEN=replace-' "$ENV_FILE" \
  && die "replace APP_UPLOAD_TOKEN in $ENV_FILE"
grep -q '^JWT_SECRET=replace-' "$ENV_FILE" \
  && die "replace JWT_SECRET in $ENV_FILE"

load_env
for required_name in ADMIN_USERNAME ADMIN_PASSWORD APP_CLIENT_TOKEN APP_UPLOAD_TOKEN JWT_SECRET; do
  [[ -n "${!required_name:-}" ]] || die "$required_name must be set in $ENV_FILE"
done
[[ ${#ADMIN_PASSWORD} -ge 12 ]] || die "ADMIN_PASSWORD must contain at least 12 characters"
[[ ${#APP_CLIENT_TOKEN} -ge 32 ]] || die "APP_CLIENT_TOKEN must contain at least 32 characters"
[[ ${#APP_UPLOAD_TOKEN} -ge 32 ]] || die "APP_UPLOAD_TOKEN must contain at least 32 characters"
[[ ${#JWT_SECRET} -ge 32 ]] || die "JWT_SECRET must contain at least 32 characters"
[[ "$APP_CLIENT_TOKEN" != "$JWT_SECRET" ]] \
  || die "APP_CLIENT_TOKEN and JWT_SECRET must be different"
[[ "$APP_UPLOAD_TOKEN" != "$APP_CLIENT_TOKEN" && "$APP_UPLOAD_TOKEN" != "$JWT_SECRET" ]] \
  || die "APP_UPLOAD_TOKEN must not reuse another token"
[[ "$ADMIN_PASSWORD" != "$APP_CLIENT_TOKEN" && "$ADMIN_PASSWORD" != "$APP_UPLOAD_TOKEN" && "$ADMIN_PASSWORD" != "$JWT_SECRET" ]] \
  || die "ADMIN_PASSWORD must not reuse another secret"

chmod 0755 "$DEPLOY_DIR"/scripts/*.sh
harden_project_permissions
prepare_data_directories

install -m 0644 "$DEPLOY_DIR/nginx/pdf.gujiu502.top.conf" \
  /etc/nginx/sites-available/pdf.gujiu502.top.conf
ln -sfn /etc/nginx/sites-available/pdf.gujiu502.top.conf \
  /etc/nginx/sites-enabled/pdf.gujiu502.top.conf
nginx -t
systemctl reload nginx

install -m 0644 "$DEPLOY_DIR/systemd/adapp.service" /etc/systemd/system/adapp.service
install -m 0644 "$DEPLOY_DIR/systemd/adapp-update.service" /etc/systemd/system/adapp-update.service
install -m 0644 "$DEPLOY_DIR/systemd/adapp-backup.service" /etc/systemd/system/adapp-backup.service
install -m 0644 "$DEPLOY_DIR/systemd/adapp-backup.timer" /etc/systemd/system/adapp-backup.timer
systemctl daemon-reload
systemctl enable --now adapp.service adapp-backup.timer

printf 'Deployment installed. Check: systemctl status adapp.service\n'
