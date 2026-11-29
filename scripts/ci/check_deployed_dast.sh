#!/usr/bin/env bash
# Runs ZAP baseline against both approved deployed synthetic HTTP endpoints.
set -euo pipefail
: "${IDENTITY_HTTP_URL:?set IDENTITY_HTTP_URL}"
: "${CONFIG_HTTP_URL:?set CONFIG_HTTP_URL}"
: "${DAST_OUTPUT_DIR:?set DAST_OUTPUT_DIR}"
mkdir -p "$DAST_OUTPUT_DIR"
image="${ZAP_IMAGE:-zaproxy/zap-stable:latest}"
rules="$(cd "$(dirname "$0")/../.." && pwd)/config/quality-gates/zap-baseline-rules.tsv"
set +e
docker run --rm --network host -v "$DAST_OUTPUT_DIR:/zap/wrk:rw" \
  -v "$rules:/zap/wrk/zap-baseline-rules.tsv:ro" "$image" \
  zap-baseline.py -c zap-baseline-rules.tsv -t "$IDENTITY_HTTP_URL" -J identity-zap.json -r identity-zap.html
identity_status=$?
docker run --rm --network host -v "$DAST_OUTPUT_DIR:/zap/wrk:rw" \
  -v "$rules:/zap/wrk/zap-baseline-rules.tsv:ro" "$image" \
  zap-baseline.py -c zap-baseline-rules.tsv -t "$CONFIG_HTTP_URL" -J config-zap.json -r config-zap.html
config_status=$?
set -e
if [[ "$identity_status" -ne 0 || "$config_status" -ne 0 ]]; then
  printf 'FAIL: ZAP baseline returned identity=%s config=%s.\n' "$identity_status" "$config_status" >&2
  exit 1
fi
printf 'PASS: ZAP baseline completed without policy-blocking findings.\n'
