#!/bin/sh
# Load only after import: no Telegram credential record or secret in Docker metadata.
set -eu
case "$SUMAK_ENVIRONMENT" in DEV|QA|PROD) ;; *) exit 1 ;; esac
log() {
  printf '{"timestamp":"%s","level":"%s","service":"n8n","version":"1","environment":"%s","message":"%s","operation":"workflow_import","correlation_id":"%s","trace_id":null,"span_id":null}\n' \
    "$(date -u +%FT%TZ)" "$1" "$SUMAK_ENVIRONMENT" "$2" "$correlation"
}
correlation=$(cat /proc/sys/kernel/random/uuid)
trap 'log ERROR "workflow bootstrap failed"' EXIT
log INFO "importing notification workflow"
n8n import:workflow --input=/opt/sumak/workflows/sumak-notify-telegram.json
n8n publish:workflow --id=sumakNotifyTg001
SUMAK_NOTIFY_WEBHOOK_CREDENTIAL=$(cat /run/notify/webhook-credential)
SUMAK_NOTIFY_WEBHOOK_HMAC_KEY=$(cat /run/notify/webhook-hmac-key)
TELEGRAM_BOT_TOKEN=$(cat /run/notify/telegram-bot-token)
SUMAK_TELEGRAM_TEST_CHAT_ID=$(cat /run/notify/telegram-test-chat-id)
test -n "$SUMAK_NOTIFY_WEBHOOK_CREDENTIAL"
test -n "$SUMAK_NOTIFY_WEBHOOK_HMAC_KEY"
test "$SUMAK_NOTIFY_WEBHOOK_CREDENTIAL" != "$SUMAK_NOTIFY_WEBHOOK_HMAC_KEY"
case "$TELEGRAM_BOT_TOKEN" in ""|__UNSET__) exit 1 ;; esac
case "$SUMAK_TELEGRAM_TEST_CHAT_ID" in ""|__UNSET__) exit 1 ;; esac
export SUMAK_NOTIFY_WEBHOOK_CREDENTIAL SUMAK_NOTIFY_WEBHOOK_HMAC_KEY
export TELEGRAM_BOT_TOKEN SUMAK_TELEGRAM_TEST_CHAT_ID
# "Connect with Telegram": only where the environment has a private path to notification-svc.
if [ "${SUMAK_TELEGRAM_POLLING:-false}" = "true" ]; then
  test -n "${SUMAK_TELEGRAM_LINK_URL:-}"
  SUMAK_TELEGRAM_LINK_CREDENTIAL=$(cat /run/notify/telegram-link-credential)
  SUMAK_TELEGRAM_LINK_HMAC_KEY=$(cat /run/notify/telegram-link-hmac-key)
  test -n "$SUMAK_TELEGRAM_LINK_CREDENTIAL"
  test -n "$SUMAK_TELEGRAM_LINK_HMAC_KEY"
  test "$SUMAK_TELEGRAM_LINK_CREDENTIAL" != "$SUMAK_TELEGRAM_LINK_HMAC_KEY"
  export SUMAK_TELEGRAM_LINK_CREDENTIAL SUMAK_TELEGRAM_LINK_HMAC_KEY
  log INFO "importing Telegram link workflow"
  n8n import:workflow --input=/opt/sumak/workflows/sumak-telegram-link.json
  n8n publish:workflow --id=sumakTelegramLink001
else
  log DEBUG "Telegram link polling disabled"
  # An earlier run may have left it published.
  n8n unpublish:workflow --id=sumakTelegramLink001 >/dev/null 2>&1 || true
fi
log INFO "starting notification workflow"
exec n8n start
