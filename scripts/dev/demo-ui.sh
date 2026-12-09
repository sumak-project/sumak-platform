#!/usr/bin/env bash
# Usage: scripts/dev/demo-ui.sh [web|mobile|phone]
#   web     web login at http://localhost:5173 (default)
#   mobile  proxy plus the mobile app in the browser at http://localhost:8081
#   phone   proxy exposed to the local network plus Expo Go (QR code)
set -euo pipefail
mode=${1:-web}
case $mode in web | mobile | phone) ;; *) echo "usage: $0 [web|mobile|phone]" >&2; exit 1 ;; esac
root=$(cd "$(dirname "$0")/../.." && pwd)
web=$root/apps/admin-web
mobile=$root/apps/mobile

install() { [[ -d $1/node_modules ]] || (cd "$1" && npm ci --no-audit --no-fund); }

if [[ ! -f $web/.env.local ]]; then
  cp "$web/.env.example" "$web/.env.local"
  echo "Created apps/admin-web/.env.local from the example (DEV through the ALB)."
fi
install "$web"

if [[ $mode == web ]]; then
  cd "$web" && exec npm run dev
fi

install "$mobile"
[[ $mode == phone ]] && export SUMAK_PROXY_LAN=true
(cd "$web" && exec node_modules/.bin/vite) &
proxy=$!
trap 'kill "$proxy" 2>/dev/null || true' EXIT
sleep 2
kill -0 "$proxy" 2>/dev/null || { echo "The proxy did not start (is port 5173 in use?)" >&2; exit 1; }
cd "$mobile"
if [[ $mode == mobile ]]; then npx expo start --web; else npx expo start --go --lan; fi
