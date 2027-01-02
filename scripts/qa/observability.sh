#!/usr/bin/env bash
# Usage: scripts/qa/observability.sh [service ...]   (default: every service with a <name>-env ConfigMap)
# Applies infra/k8s/qa/observability.yaml (collector, Prometheus, Grafana) and points the services' Micrometer OTLP
# metrics at the collector. Idempotent. Use KUBECTL="kubectl --server=..." when going through the tunnel.
# Grafana: kubectl -n sumak-qa port-forward svc/grafana 3000:3000  -> http://127.0.0.1:3000 (admin / admin).
set -euo pipefail
K="${KUBECTL:-kubectl} -n sumak-qa"
root=$(cd "$(dirname "$0")/../.." && pwd)
$K apply -f "$root/infra/k8s/qa/observability.yaml"
if [[ $# -gt 0 ]]; then names=("$@"); else
  mapfile -t names < <($K get cm -o name | sed -n 's#^configmap/\(.*-svc\)-env$#\1#p; s#^configmap/\(api-gateway\|bff-admin\)-env$#\1#p')
fi
for n in "${names[@]}"; do
  $K patch cm "$n-env" --type merge -p '{"data":{"MANAGEMENT_OTLP_METRICS_EXPORT_URL":"http://otel-collector:4318/v1/metrics"}}' >/dev/null
  $K rollout restart "deploy/$n" >/dev/null
  echo "metrics -> collector: $n"
done
