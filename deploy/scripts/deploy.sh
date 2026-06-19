#!/usr/bin/env bash
set -Eeuo pipefail

# shellcheck source=common.sh
source "$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/common.sh"

require_command docker
require_command curl
load_env
acquire_deploy_lock
docker compose version >/dev/null
prepare_data_directories
compose config --quiet

if ! docker image inspect "${APP_IMAGE:-adapp-server:local}" >/dev/null 2>&1; then
  printf 'Application image is missing; building it now.\n'
  compose build server
fi

compose up -d --remove-orphans server
wait_for_health
