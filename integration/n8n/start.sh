#!/bin/sh
# Imports the versioned workflows, publishes them and starts n8n.
# The "Connect with Telegram" workflow polls getUpdates, so it is published only when
# SUMAK_TELEGRAM_POLLING=true (a real bot; the local Telegram stub has no getUpdates).
set -eu

n8n import:workflow --input=/opt/sumak/workflows/sumak-notify-telegram.json
n8n publish:workflow --id=sumakNotifyTg001
n8n import:workflow --input=/opt/sumak/workflows/sumak-telegram-link.json
if [ "${SUMAK_TELEGRAM_POLLING:-false}" = "true" ]; then
  n8n publish:workflow --id=sumakTelegramLink001
else
  # An earlier run may have left it published.
  n8n unpublish:workflow --id=sumakTelegramLink001 || true
fi
exec n8n start
