#!/usr/bin/env bash
set -Eeuo pipefail

# shellcheck source=common.sh
source "$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)/common.sh"

require_command docker
require_command curl
load_env
acquire_deploy_lock

if [[ "${1:-}" == "--pull-source" ]]; then
  require_command git
  git -C "$PROJECT_ROOT" rev-parse --is-inside-work-tree >/dev/null 2>&1 \
    || die "$PROJECT_ROOT is not a Git working tree"
  git -C "$PROJECT_ROOT" pull --ff-only
elif [[ $# -gt 0 ]]; then
  die "usage: $0 [--pull-source]"
fi

prepare_data_directories
harden_project_permissions
compose config --quiet
compose build --pull server
compose up -d --remove-orphans server
wait_for_health
docker image prune -f >/dev/null 2>&1 || true
