#!/usr/bin/env bash
# Leveled JSON log helpers (AGENTS.md logging standard): DEBUG, INFO, WARN, ERROR. No FATAL, no secrets.
# Usage: LOG_SERVICE=name LOG_OPERATION=op; log_info "message" ["error_code"]. DEBUG is shown when LOG_DEBUG=1.
LOG_SERVICE="${LOG_SERVICE:-sumak-local}"
LOG_OPERATION="${LOG_OPERATION:-local-stack}"
LOG_ENVIRONMENT="${LOG_ENVIRONMENT:-local}"
LOG_VERSION="${LOG_VERSION:-local}"
LOG_CORRELATION_ID="${LOG_CORRELATION_ID:-$(date -u +%s)-$$}"

_log() {
  local level="$1" message="$2" code="${3:-}" extra=""
  message="${message//\\/\\\\}"
  message="${message//\"/\\\"}"
  [ -n "$code" ] && extra=",\"error_code\":\"${code}\""
  printf '{"timestamp":"%s","level":"%s","service":"%s","version":"%s","environment":"%s","message":"%s","correlation_id":"%s","operation":"%s"%s}\n' \
    "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$level" "$LOG_SERVICE" "$LOG_VERSION" "$LOG_ENVIRONMENT" \
    "$message" "$LOG_CORRELATION_ID" "$LOG_OPERATION" "$extra" >&2
}
log_debug() { [ "${LOG_DEBUG:-0}" = "1" ] && _log DEBUG "$1" || true; }
log_info()  { _log INFO "$1"; }
log_warn()  { _log WARN "$1" "${2:-}"; }
log_error() { _log ERROR "$1" "${2:-}"; }
