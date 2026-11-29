#!/bin/sh
# Imports the Telegram credential and the versioned workflow, publishes it and starts n8n.
set -eu

credential_file=$(mktemp)
trap 'rm -f "$credential_file"' EXIT

# n8n encrypts the credential on import; the plain file lives only inside the container.
node -e '
  require("fs").writeFileSync(process.argv[1], JSON.stringify([{
    id: "sumakTelegramBot1",
    name: "SUMAK Telegram test bot",
    type: "telegramApi",
    data: {
      accessToken: process.env.TELEGRAM_BOT_TOKEN,
      baseUrl: process.env.TELEGRAM_API_BASE_URL,
    },
  }]), { mode: 0o600 });
' "$credential_file"

n8n import:credentials --input="$credential_file"
rm -f "$credential_file"
n8n import:workflow --input=/opt/sumak/workflows/sumak-notify-telegram.json
n8n publish:workflow --id=sumakNotifyTg001
unset TELEGRAM_BOT_TOKEN
exec n8n start
