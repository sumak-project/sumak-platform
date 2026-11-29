#!/bin/sh
# Imports the versioned workflow, publishes it and starts n8n.
set -eu

n8n import:workflow --input=/opt/sumak/workflows/sumak-notify-telegram.json
n8n publish:workflow --id=sumakNotifyTg001
exec n8n start
