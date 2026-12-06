#!/usr/bin/env bash
# One command for the local DEV stack: ./stack.sh up|down|reset|status|smoke|config [profile...]
# Default profiles: core messaging telemetry identity automation apps. Logs are JSON on stderr (lib/log.sh).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
LOG_SERVICE=stack-sh
LOG_OPERATION="${1:-help}"
# shellcheck source=lib/log.sh
source lib/log.sh

ALL_PROFILES=(core messaging telemetry identity automation apps)
cmd="${1:-help}"; shift || true
profiles=("$@"); [ "${#profiles[@]}" -eq 0 ] && profiles=("${ALL_PROFILES[@]}")

compose() {
  local args=(-f compose.yaml --env-file "${ENV_FILE:-.env}")
  for p in "${profiles[@]}"; do args+=(--profile "$p"); done
  docker compose "${args[@]}" "$@"
}

ensure_env() {
  if [ ! -f .env ]; then
    cp .env.example .env
    log_warn "created .env from .env.example (throwaway local values; keep it out of git)"
  fi
}

case "$cmd" in
  up)
    ensure_env
    log_info "starting profiles: ${profiles[*]}"
    compose up -d --build --wait --wait-timeout 300 || { log_error "stack did not become healthy" STACK_UNHEALTHY; compose ps >&2; exit 1; }
    log_info "stack healthy; run ./stack.sh smoke to verify"
    ;;
  down)
    log_info "stopping profiles: ${profiles[*]} (volumes kept)"
    compose down
    ;;
  reset)
    log_warn "removing containers AND volumes (all local synthetic data is lost)" DATA_RESET
    compose down -v --remove-orphans
    ;;
  status)
    compose ps
    ;;
  config)
    ensure_env
    compose config --quiet && log_info "compose config valid"
    ;;
  smoke)
    ensure_env
    ./smoke.sh
    ;;
  *)
    echo "usage: $0 {up|down|reset|status|config|smoke} [profile...]  (profiles: ${ALL_PROFILES[*]})" >&2
    [ "$cmd" = help ] || exit 2
    ;;
esac
