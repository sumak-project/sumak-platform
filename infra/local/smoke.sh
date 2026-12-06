#!/usr/bin/env bash
# Smoke checks for every running profile. Exit non-zero on any failure. JSON logs on stderr, no secrets printed.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
LOG_SERVICE=smoke-sh
LOG_OPERATION=smoke
# shellcheck source=lib/log.sh
source lib/log.sh
set -a; source "${ENV_FILE:-.env}"; set +a

DC=(docker compose -f compose.yaml --env-file "${ENV_FILE:-.env}" --profile core --profile messaging --profile telemetry --profile identity --profile automation)
fail=0
ok()  { log_info "PASS $1"; }
bad() { log_error "FAIL $1" SMOKE_FAILED; fail=1; }
check() { local name="$1"; shift; if "$@" >/dev/null 2>&1; then ok "$name"; else bad "$name"; fi; }
running() { [ -n "$("${DC[@]}" ps --status running --services 2>/dev/null | grep -x "$1")" ]; }
retry() { local n="$1"; shift; for _ in $(seq "$n"); do "$@" >/dev/null 2>&1 && return 0; sleep 2; done; return 1; }

# Container health for every running service that defines a healthcheck.
for svc in $("${DC[@]}" ps --status running --services); do
  state=$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}nohealthcheck{{end}}' "$("${DC[@]}" ps -q "$svc")" 2>/dev/null)
  case "$state" in
    healthy) ok "container $svc healthy" ;;
    nohealthcheck) log_debug "container $svc has no healthcheck; checked from the host below" ;;
    *) bad "container $svc is $state" ;;
  esac
done

if running postgres; then
  for owner in identity citizen notification config; do
    upper=$(echo "$owner" | tr '[:lower:]' '[:upper:]'); eval "pw=\${${upper}_RUNTIME_PASSWORD}"
    pg() { "${DC[@]}" exec -T -e PGPASSWORD="$pw" postgres psql -h 127.0.0.1 -U "${owner}_runtime" -d "$1" -tAc 'select 1'; }
    check "postgres ${owner}_runtime reads sumak_${owner}" pg "sumak_${owner}"
    for other in identity citizen notification config; do
      [ "$other" = "$owner" ] && continue
      if pg "sumak_${other}" >/dev/null 2>&1; then bad "postgres ${owner}_runtime must NOT connect to sumak_${other}"; else ok "postgres ${owner}_runtime denied on sumak_${other}"; fi
    done
  done
fi

if running kafka; then
  topic="smoke.$(date +%s)"; k=/opt/kafka/bin
  kt() { "${DC[@]}" exec -T kafka "$@"; }
  check "kafka create topic" kt $k/kafka-topics.sh --bootstrap-server localhost:9092 --create --topic "$topic" --partitions 1 --replication-factor 1
  echo "smoke-message" | kt $k/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic "$topic" >/dev/null 2>&1
  if kt $k/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic "$topic" --from-beginning --max-messages 1 --timeout-ms 15000 2>/dev/null | grep -q smoke-message; then ok "kafka produce/consume"; else bad "kafka produce/consume"; fi
  kt $k/kafka-topics.sh --bootstrap-server localhost:9092 --delete --topic "$topic" >/dev/null 2>&1
fi

if running rabbitmq; then
  api="http://127.0.0.1:${RABBITMQ_MANAGEMENT_PORT:-25672}/api"; auth="${RABBITMQ_USER}:${RABBITMQ_PASSWORD}"
  check "rabbitmq declare queue" curl -fsS -u "$auth" -X PUT -H 'content-type: application/json' -d '{"durable":false,"auto_delete":true}' "$api/queues/dev/smoke"
  check "rabbitmq publish" curl -fsS -u "$auth" -X POST -H 'content-type: application/json' -d '{"properties":{},"routing_key":"smoke","payload":"smoke-message","payload_encoding":"string"}' "$api/exchanges/dev/amq.default/publish"
  if curl -fsS -u "$auth" -X POST -H 'content-type: application/json' -d '{"count":1,"ackmode":"ack_requeue_false","encoding":"auto"}' "$api/queues/dev/smoke/get" | grep -q smoke-message; then ok "rabbitmq get"; else bad "rabbitmq get"; fi
  curl -fsS -u "$auth" -X DELETE "$api/queues/dev/smoke" >/dev/null 2>&1
fi

if running otel-collector; then
  check "otel collector health" curl -fsS "http://127.0.0.1:${OTEL_HEALTH_PORT:-13133}/"
  check "loki ready" curl -fsS "http://127.0.0.1:${LOKI_PORT:-13100}/ready"
  check "tempo ready" retry 30 curl -fsS "http://127.0.0.1:${TEMPO_PORT:-13200}/ready"
  trace_id=$(openssl rand -hex 16); span_id=$(openssl rand -hex 8); now=$(date +%s)
  payload="{\"resourceSpans\":[{\"resource\":{\"attributes\":[{\"key\":\"service.name\",\"value\":{\"stringValue\":\"smoke-sh\"}}]},\"scopeSpans\":[{\"spans\":[{\"traceId\":\"$trace_id\",\"spanId\":\"$span_id\",\"name\":\"smoke-span\",\"kind\":1,\"startTimeUnixNano\":\"${now}000000000\",\"endTimeUnixNano\":\"${now}500000000\"}]}]}]}"
  check "otlp span accepted" curl -fsS -X POST -H 'content-type: application/json' -d "$payload" "http://127.0.0.1:${OTLP_HTTP_PORT:-14318}/v1/traces"
  dbg() { "${DC[@]}" logs otel-collector 2>&1 | grep -q '"otelcol.signal":"traces".*"spans":1'; }
  if retry 15 dbg; then ok "span visible in collector debug exporter"; else bad "span visible in collector debug exporter"; fi
  check "span stored in tempo" retry 20 curl -fsS "http://127.0.0.1:${TEMPO_PORT:-13200}/api/traces/$trace_id"
  check "grafana datasources" curl -fsS -u "${GRAFANA_ADMIN_USER}:${GRAFANA_ADMIN_PASSWORD}" "http://127.0.0.1:${GRAFANA_PORT:-13000}/api/datasources"
fi

if running keycloak; then
  check "keycloak realm sumak-dev" curl -fsS "http://127.0.0.1:${KEYCLOAK_PORT:-18080}/realms/sumak-dev/.well-known/openid-configuration"
fi
if running openldap; then
  check "ldap synthetic staff" "${DC[@]}" exec -T openldap ldapsearch -x -H ldap://localhost -D cn=admin,dc=sumak,dc=local -w "$LDAP_ADMIN_PASSWORD" -b ou=staff,dc=sumak,dc=local uid=synthetic.admin dn
fi

if running n8n; then
  check "n8n healthz" curl -fsS "http://127.0.0.1:${N8N_PORT:-15679}/healthz"
  check "telegram stub" curl -fsS "http://127.0.0.1:${TELEGRAM_STUB_PORT:-18081}/calls"
fi

if [ "$fail" -ne 0 ]; then log_error "smoke finished with failures" SMOKE_FAILED; exit 1; fi
log_info "smoke finished: all checks passed"
