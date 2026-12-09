#!/usr/bin/env bash
# Runs the load gate against the running ephemeral stack.
# Requires SUMAK_DEMO_PASSWORD_DEV. Usage: run_load.sh <git sha> <evidence.json>
set -euo pipefail

source_sha="${1:?usage: run_load.sh <git sha> <evidence.json>}"
evidence="${2:?missing evidence path}"
: "${SUMAK_DEMO_PASSWORD_DEV:?}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

observed=()
for service in api-gateway bff-admin identity-svc config-svc postgres keycloak; do
  observed+=(--observe-container "sumak-e2e-$service-1")
done

python3 "$here/../../scripts/ci/run_load_stress_gate.py" \
  --source-sha "$source_sha" --evidence "$evidence" \
  --target http://127.0.0.1:18443 \
  --script "$here/load.js" --pass-env SUMAK_DEMO_PASSWORD_DEV \
  --synthetic-dataset synthetic-demo-accounts-and-age-thresholds-v1 \
  --concurrency 10 --duration 60s --max-p95-ms 2000 --max-http-error-rate 0 \
  --k6-image grafana/k6@sha256:3ddc8b1a33a2c3d8edc6e99b6a762ae36cba08788463458f5e6a7703e14eb77d \
  "${observed[@]}"
