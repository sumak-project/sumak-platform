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

# Sets KEY=VALUE in .env (replaces or appends); the value is never printed.
set_env() {
  python3 - "$1" "$2" <<'PY'
import pathlib, sys
key, value = sys.argv[1], sys.argv[2]
path = pathlib.Path(".env")
lines = [l for l in path.read_text().splitlines() if not l.startswith(key + "=")]
lines.append(f"{key}={value}")
path.write_text("\n".join(lines) + "\n")
PY
}

# Keys added to .env.example after .env was created (for example the Telegram link secrets) are appended.
sync_new_env_keys() {
  local line key
  while IFS= read -r line; do
    key="${line%%=*}"
    [ -n "$key" ] && ! grep -q "^${key}=" .env && { echo "$line" >> .env; log_warn "added missing $key to .env from .env.example"; }
  done < <(grep -E '^[A-Z0-9_]+=' .env.example)
  return 0
}

# TELEGRAM_MODE=stub (default): the local Bot API stub, nothing leaves the machine.
# TELEGRAM_MODE=real: the real bot, token and chat id read from ~/.sumak/telegram.json (keys token, chat) into
# the git-ignored .env; n8n polls getUpdates (no public URL needed) and any registered webhook is deleted first.
apply_telegram_mode() {
  case "${TELEGRAM_MODE:-stub}" in
    stub)
      set_env TELEGRAM_BOT_TOKEN "$(grep -E '^TELEGRAM_BOT_TOKEN=' .env.example | cut -d= -f2-)"
      set_env SUMAK_TELEGRAM_TEST_CHAT_ID "$(grep -E '^SUMAK_TELEGRAM_TEST_CHAT_ID=' .env.example | cut -d= -f2-)"
      set_env TELEGRAM_API_BASE_URL ""
      set_env SUMAK_TELEGRAM_POLLING false
      set_env NOTIFICATION_TELEGRAM_BOT_USERNAME ""
      log_info "Telegram mode: stub"
      ;;
    real)
      local file="${SUMAK_TELEGRAM_FILE:-$HOME/.sumak/telegram.json}"
      [ -r "$file" ] || { log_error "TELEGRAM_MODE=real needs $file (keys token, chat)" TELEGRAM_CONFIG_MISSING; exit 1; }
      python3 - "$file" <<'PY' || { log_error "cannot read token/chat from the Telegram file" TELEGRAM_CONFIG_INVALID; exit 1; }
import json, pathlib, sys
data = json.load(open(sys.argv[1]))
assert data["token"] and str(data["chat"]).lstrip("-").isdigit()
env = pathlib.Path(".env")
keep = [l for l in env.read_text().splitlines() if l.split("=")[0] not in ("TELEGRAM_BOT_TOKEN", "SUMAK_TELEGRAM_TEST_CHAT_ID")]
keep += ["TELEGRAM_BOT_TOKEN=" + data["token"], "SUMAK_TELEGRAM_TEST_CHAT_ID=" + str(data["chat"])]
env.write_text("\n".join(keep) + "\n")
PY
      set_env TELEGRAM_API_BASE_URL https://api.telegram.org
      set_env SUMAK_TELEGRAM_POLLING true
      set_env NOTIFICATION_TELEGRAM_BOT_USERNAME sumak_platform_bot
      # getUpdates conflicts with a registered webhook (HTTP 409), so remove it; the token goes through stdin, not argv.
      local token; token=$(grep -E '^TELEGRAM_BOT_TOKEN=' .env | cut -d= -f2-)
      if printf 'url = "https://api.telegram.org/bot%s/deleteWebhook"\n' "$token" | curl -fsS -K - -o /dev/null; then
        log_info "Telegram mode: real bot sumak_platform_bot (webhook deleted; n8n polls getUpdates)"
      else
        log_warn "could not delete the Telegram webhook; polling may answer 409 until it is removed" TELEGRAM_DELETE_WEBHOOK_FAILED
      fi
      ;;
    *) log_error "TELEGRAM_MODE must be stub or real" TELEGRAM_MODE_INVALID; exit 2 ;;
  esac
}

# Self-signed certificate of the local n8n TLS edge (no domain needed). config-svc pins it; it is git-ignored.
ensure_tls() {
  if [ ! -s .tls/n8n-edge.crt ] || [ ! -s .tls/n8n-edge.key ]; then
    mkdir -p .tls
    openssl req -x509 -newkey rsa:2048 -nodes -days 730 -subj "/CN=sumak-local-n8n-edge" \
      -addext "subjectAltName=DNS:n8n-edge,DNS:localhost,IP:127.0.0.1" \
      -keyout .tls/n8n-edge.key -out .tls/n8n-edge.crt 2>/dev/null
    chmod 644 .tls/n8n-edge.crt .tls/n8n-edge.key
    log_warn "created self-signed certificate for the local n8n edge in .tls/ (throwaway; keep it out of git)"
  fi
}

# One-shot jobs that must run again on every `up` (images are rebuilt under the same tag, so compose would otherwise keep the
# old exited container): all *-migration jobs run before their service, keycloak-events-init and keycloak-session-flow-init after keycloak is (re)created.
rerun_one_shots() {
  local jobs; jobs=$(compose config --services | grep -E -- '-migration$|^keycloak-events-init$|^keycloak-session-flow-init$' || true)
  [ -z "$jobs" ] && return 0
  log_info "removing finished one-shot jobs so up runs them again: $(echo "$jobs" | tr '\n' ' ')"
  # shellcheck disable=SC2086
  compose rm -f -s $jobs >/dev/null 2>&1 || true
}

# FCM push: the Firebase service-account JSON must be readable by uid 10001 inside the container.
# Keep mode 600 with: setfacl -m u:10001:r <file>
case "$cmd" in
  up)
    ensure_env
    sync_new_env_keys
    apply_telegram_mode
    ensure_tls
    log_info "starting profiles: ${profiles[*]}"
    rerun_one_shots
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
    sync_new_env_keys
    ensure_tls
    compose config --quiet && log_info "compose config valid"
    ;;
  smoke)
    ensure_env
    sync_new_env_keys
    ./smoke.sh
    ;;
  *)
    echo "usage: $0 {up|down|reset|status|config|smoke} [profile...]  (profiles: ${ALL_PROFILES[*]})" >&2
    [ "$cmd" = help ] || exit 2
    ;;
esac
