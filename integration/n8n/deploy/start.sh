#!/bin/sh
# Imports the versioned workflow and credential on each n8n container start. A second
# environment gets a derived copy of the workflow when its webhook secrets are set.
set -eu

credential_file=$(mktemp)
trap 'rm -f "$credential_file"' EXIT
node -e '
  require("fs").writeFileSync(process.argv[1], JSON.stringify([{
    id: "sumakTelegramBot1",
    name: "SUMAK Telegram test bot",
    type: "telegramApi",
    data: { accessToken: process.env.TELEGRAM_BOT_TOKEN },
  }]), { mode: 0o600 });
' "$credential_file"

source_export=/opt/sumak/workflows/sumak-notify-telegram.json
n8n import:credentials --input="$credential_file"
rm -f "$credential_file"
n8n import:workflow --input="$source_export"
n8n publish:workflow --id=sumakNotifyTg001
if [ -n "${QA_SUMAK_NOTIFY_WEBHOOK_CREDENTIAL:-}" ]; then
  node /opt/sumak/render-workflow.js "$source_export" QA /tmp/sumak-notify-telegram-qa.json
  n8n import:workflow --input=/tmp/sumak-notify-telegram-qa.json
  n8n publish:workflow --id=sumakNotifyTgQA
fi
# The workflow builds the Telegram address from the environment, so nothing is unset.
exec n8n start
