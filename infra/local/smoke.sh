#!/usr/bin/env bash
# Smoke checks for every running profile. Exit non-zero on any failure. JSON logs on stderr, no secrets printed.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
LOG_SERVICE=smoke-sh
LOG_OPERATION=smoke
# shellcheck source=lib/log.sh
source lib/log.sh
# shellcheck source=lib/jwt.sh
source lib/jwt.sh
set -a; source "${ENV_FILE:-.env}"; set +a

DC=(docker compose -f compose.yaml --env-file "${ENV_FILE:-.env}" --profile core --profile messaging --profile telemetry --profile identity --profile automation --profile apps)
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
  dbg() { local out; out=$("${DC[@]}" logs otel-collector 2>&1) || return 1; grep -q '"otelcol.signal":"traces".*"spans":1' <<<"$out"; }
  if retry 15 dbg; then ok "span visible in collector debug exporter"; else bad "span visible in collector debug exporter"; fi
  check "span stored in tempo" retry 20 curl -fsS "http://127.0.0.1:${TEMPO_PORT:-13200}/api/traces/$trace_id"
  check "grafana datasources" curl -fsS -u "${GRAFANA_ADMIN_USER}:${GRAFANA_ADMIN_PASSWORD}" "http://127.0.0.1:${GRAFANA_PORT:-13000}/api/datasources"
fi

if running keycloak; then
  check "keycloak realm sumak-dev" curl -fsS "http://127.0.0.1:${KEYCLOAK_PORT:-18080}/realms/sumak-dev/.well-known/openid-configuration"
  # A stale theme mount makes Keycloak fall back to the default theme: the login page must reference /resources/.../login/sumak/.
  kc_login_theme() {
    curl -fsS "http://127.0.0.1:${KEYCLOAK_PORT:-18080}/realms/sumak-dev/protocol/openid-connect/auth?client_id=sumak-local-cli&response_type=code&scope=openid&redirect_uri=http%3A%2F%2Flocalhost%3A9%2Fcb&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&code_challenge_method=S256" | grep -q '/login/sumak/'
  }
  check "keycloak login page serves the sumak theme" retry 5 kc_login_theme

  # SCRUM-261: one admin-web session per administrator. Two browsers (cookie jars) of the demo admin: the second one gets
  # the confirmation page; Cancelar keeps the first session, Continuar ends it. Needs the apps profile (admin seed + flow job).
  # shellcheck source=lib/pkce_session.sh
  source lib/pkce_session.sh
  if admin_sessions >/dev/null 2>&1; then
    single_admin_session() {
      local d; d=$(mktemp -d) || return 1
      local ok=1 rt1 rt2
      admin_clear_sessions || return 1
      pkce_login "$d/a" && [ "$PKCE_STATE" = code ] || ok=0
      rt1=$(pkce_refresh_token)
      [ "$ok" = 1 ] && { pkce_login "$d/b"; [ "$PKCE_STATE" = confirm ] || ok=0; }
      [ "$ok" = 1 ] && { pkce_answer "$d/b" cancel; [ "$PKCE_STATE" = denied ] && refresh_works "$rt1" && [ "$(admin_sessions)" = 1 ] || ok=0; }
      [ "$ok" = 1 ] && { pkce_login "$d/b"; [ "$PKCE_STATE" = confirm ] || ok=0; }
      [ "$ok" = 1 ] && { pkce_answer "$d/b" continue; [ "$PKCE_STATE" = code ] || ok=0; rt2=$(pkce_refresh_token); }
      [ "$ok" = 1 ] && { ! refresh_works "$rt1" && refresh_works "$rt2" && [ "$(admin_sessions)" = 1 ] || ok=0; }
      # A reload in the replaced browser must ask for credentials again (no silent sign-in through the SSO cookie).
      [ "$ok" = 1 ] && { ! pkce_silent "$d/a" && [ "$(admin_sessions)" = 1 ] || ok=0; }
      admin_clear_sessions || true
      find "$d" -type f -delete; rmdir "$d"
      [ "$ok" = 1 ]
    }
    check "keycloak single admin session: confirmation page, Cancelar keeps, Continuar replaces (SCRUM-261)" retry 2 single_admin_session
  else
    log_warn "single admin session check skipped (demo administrator not seeded: apps profile not run)"
  fi
fi
if running ad; then
  adq() { "${DC[@]}" exec -T -e LDAPTLS_CACERT=/etc/sumak-ad/trust/ad-ca.crt ad ldapsearch -x -H "ldaps://${AD_HOSTNAME:-ad}:636" -D "$AD_BIND_DN" -w "$AD_BIND_PASSWORD" -b "$AD_USERS_DN" "$@"; }
  check "ad ldaps bind (TLS verified by the DC certificate)" adq -s base dn
  ad_staff_count() { [ "$(adq "(employeeID=99*)" dn | grep -c '^dn:')" -eq 30 ]; }
  check "ad 30 staff exist (first-login seed, SCRUM-246)" ad_staff_count
fi

if running n8n; then
  check "n8n healthz" curl -fsS "http://127.0.0.1:${N8N_PORT:-15679}/healthz"
  check "telegram stub" curl -fsS "http://127.0.0.1:${TELEGRAM_STUB_PORT:-18081}/calls"
fi

if running n8n-edge; then
  edge="https://localhost:${N8N_EDGE_PORT:-18443}"
  check "n8n edge TLS with the pinned certificate" curl -fsS --cacert .tls/n8n-edge.crt "$edge/healthz"
  # Without the pin the self-signed certificate must be refused (a client trusting only public CAs).
  if curl -fsS "$edge/healthz" >/dev/null 2>&1; then bad "n8n edge must be refused without the pinned certificate"; else ok "n8n edge refused without the pinned certificate"; fi
  check "n8n edge hides every other path (404)" bash -c "[ \"\$(curl -s -o /dev/null -w '%{http_code}' --cacert .tls/n8n-edge.crt $edge/rest/login)\" = 404 ]"
  # An unsigned POST reaches the workflow and is rejected there, which proves the route through the edge.
  check "n8n edge routes the notify path to n8n (unsigned POST is a 4xx from n8n, not 404 or 5xx)" bash -c "c=\$(curl -s -o /dev/null -w '%{http_code}' --cacert .tls/n8n-edge.crt -X POST -H 'Content-Type: application/json' -d '{}' $edge/hooks/v1/notify-telegram); [ \"\$c\" -ge 400 ] && [ \"\$c\" -lt 500 ] && [ \"\$c\" != 404 ]"
fi

if running identity-svc; then
  # Application services: readiness over HTTP, gRPC port open, migrations applied, topics created, traces in Tempo.
  declare -A http=( [identity]="${IDENTITY_HTTP_PORT:-18101}" [config]="${CONFIG_HTTP_PORT:-18102}" [citizen]="${CITIZEN_HTTP_PORT:-18103}" [notification]="${NOTIFICATION_HTTP_PORT:-18104}" )
  declare -A grpc=( [identity]="${IDENTITY_GRPC_PORT:-19101}" [config]="${CONFIG_GRPC_PORT:-19102}" [citizen]="${CITIZEN_GRPC_HOST_PORT:-19103}" [notification]="${NOTIFICATION_GRPC_HOST_PORT:-19104}" )
  for app in identity config citizen notification; do
    check "$app-svc /health/ready 200" curl -fsS "http://127.0.0.1:${http[$app]}/health/ready"
    check "$app-svc /health/live 200" curl -fsS "http://127.0.0.1:${http[$app]}/health/live"
    check "$app-svc gRPC port open" bash -c "exec 3<>/dev/tcp/127.0.0.1/${grpc[$app]}"
    upper=$(echo "$app" | tr '[:lower:]' '[:upper:]'); eval "pw=\${${upper}_RUNTIME_PASSWORD}"
    migrated() { "${DC[@]}" exec -T -e PGPASSWORD="$pw" postgres psql -h 127.0.0.1 -U "${app}_runtime" -d "sumak_${app}" -tAc 'select count(*) from flyway_schema_history where success' | grep -qv '^0$'; }
    check "$app migrations applied (flyway_schema_history)" migrated
  done
  check "identity-svc /version" curl -fsS "http://127.0.0.1:${http[identity]}/version"
  if running kafka; then
    topics=$("${DC[@]}" exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list 2>/dev/null)
    for t in dev.sumak.identity.restricted.v1 dev.sumak.citizen_profile.restricted.v1 dev.sumak.citizen-profile.dlq.v1 dev.sumak.notification.dlq.v1 sumak.config.configuration-rule-published.v1 dev.sumak.incident.incident-reported.v1 dev.sumak.geo.location-validated.v1 dev.sumak.geo.location-rejected.v1 dev.sumak.incident.incident-status-changed.v1 dev.sumak.geo.incident-reported.dlq.v1 dev.sumak.incident.location-result.dlq.v1; do
      if grep -qx "$t" <<<"$topics"; then ok "kafka topic $t"; else bad "kafka topic $t missing"; fi
    done
  fi
  # Functional gRPC: MyProfile with the service credential (metadata "authorization: Bearer <token>", see
  # ServiceCredentialInterceptor). A random account_ref must yield NOT_FOUND (auth + DB path work);
  # no credential must yield Unauthenticated. grpcurl runs in Docker like scripts/ci/check_live_oidc.sh.
  if command -v docker >/dev/null 2>&1; then
    grpcurl_image="${GRPCURL_IMAGE:-fullstorydev/grpcurl:latest}"; proto_root="$(cd ../.. && pwd)/contracts/protobuf"
    my_profile() { # $1 = authorization header value or empty
      local hdr=(); [ -n "$1" ] && hdr=(-H "authorization: $1")
      docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto citizen/v1/citizen_service.proto "${hdr[@]}" \
        -d "{\"context\":{\"requestId\":\"smoke-$(date +%s)\"},\"accountRef\":\"$(cat /proc/sys/kernel/random/uuid)\"}" \
        "127.0.0.1:${grpc[citizen]}" sumak.citizen.v1.CitizenProfileService/MyProfile 2>&1
    }
    # Capture first: with pipefail, grep -q closing the pipe early would fail the pipeline (SIGPIPE).
    authed_ok() { local out; out=$(my_profile "Bearer ${CITIZEN_GRPC_SERVICE_TOKEN}"); grep -Eq 'NotFound|"profileRef"' <<<"$out"; }
    anon_denied() { local out; out=$(my_profile ""); grep -q 'Unauthenticated' <<<"$out"; }
    check "citizen-profile-svc gRPC MyProfile with service credential (NotFound for unknown account)" retry 5 authed_ok
    check "citizen-profile-svc gRPC MyProfile without credential is Unauthenticated" retry 3 anon_denied
    # UpdateMyProfile (SCRUM-221): synthetic profile inserted with the runtime role, then change,
    # idempotent replay and stale-version rejection. The row is removed afterwards.
    update_flow() {
      local acct cmd out psql_run
      acct=$(cat /proc/sys/kernel/random/uuid); cmd=$(cat /proc/sys/kernel/random/uuid)
      psql_run() { "${DC[@]}" exec -T -e PGPASSWORD="$CITIZEN_RUNTIME_PASSWORD" postgres psql -h 127.0.0.1 -U citizen_runtime -d sumak_citizen -tAc "$1"; }
      psql_run "insert into citizen_profile (id, account_ref, status, language, identity_version) values (gen_random_uuid(), '$acct', 'ACTIVE', 'es', 1)" >/dev/null || return 1
      call() { docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto citizen/v1/citizen_service.proto -H "authorization: Bearer ${CITIZEN_GRPC_SERVICE_TOKEN}" -d "$1" \
        "127.0.0.1:${grpc[citizen]}" sumak.citizen.v1.CitizenProfileService/UpdateMyProfile 2>&1; }
      local body="{\"accountRef\":\"$acct\",\"commandId\":\"$cmd\",\"expectedVersion\":1,\"language\":\"en\"}"
      out=$(call "$body"); grep -q '"version": "2"' <<<"$out" && grep -q '"changed": true' <<<"$out" || { psql_run "delete from citizen_profile where account_ref='$acct'" >/dev/null; return 1; }
      out=$(call "$body"); grep -q '"version": "2"' <<<"$out" || { psql_run "delete from citizen_profile where account_ref='$acct'" >/dev/null; return 1; }
      out=$(call "{\"accountRef\":\"$acct\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"expectedVersion\":1,\"language\":\"es\"}")
      local rc=0; grep -q 'VERSION_CONFLICT' <<<"$out" || rc=1
      psql_run "delete from idempotency_record where scope_key='$acct'; delete from outbox_event where aggregate_ref='$acct'; delete from citizen_profile where account_ref='$acct'" >/dev/null
      return $rc
    }
    check "citizen-profile-svc gRPC UpdateMyProfile: change, idempotent replay, stale version rejected" retry 3 update_flow
    # UpdateMyConsent (SCRUM-221 slice 2): grant, idempotent replay, same decision is a no-op,
    # revocation appends a new row. The synthetic rows are removed afterwards.
    consent_flow() {
      local acct cmd out psql_run rc=0
      acct=$(cat /proc/sys/kernel/random/uuid); cmd=$(cat /proc/sys/kernel/random/uuid)
      psql_run() { "${DC[@]}" exec -T -e PGPASSWORD="$CITIZEN_RUNTIME_PASSWORD" postgres psql -h 127.0.0.1 -U citizen_runtime -d sumak_citizen -tAc "$1"; }
      psql_run "insert into citizen_profile (id, account_ref, status, language, identity_version) values (gen_random_uuid(), '$acct', 'ACTIVE', 'es', 1)" >/dev/null || return 1
      call() { docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto citizen/v1/citizen_service.proto -H "authorization: Bearer ${CITIZEN_GRPC_SERVICE_TOKEN}" -d "$1" \
        "127.0.0.1:${grpc[citizen]}" sumak.citizen.v1.CitizenProfileService/UpdateMyConsent 2>&1; }
      local body="{\"accountRef\":\"$acct\",\"commandId\":\"$cmd\",\"purpose\":\"notifications\",\"granted\":true,\"policyVersion\":\"v1\",\"channel\":\"MOBILE\"}"
      out=$(call "$body"); { grep -q '"version": "2"' <<<"$out" && grep -q '"changed": true' <<<"$out"; } || rc=1
      out=$(call "$body"); grep -q '"version": "2"' <<<"$out" || rc=1
      out=$(call "{\"accountRef\":\"$acct\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"purpose\":\"notifications\",\"granted\":true,\"policyVersion\":\"v1\",\"channel\":\"MOBILE\"}")
      { grep -q '"version": "2"' <<<"$out" && ! grep -q '"changed": true' <<<"$out"; } || rc=1
      out=$(call "{\"accountRef\":\"$acct\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"purpose\":\"notifications\",\"granted\":false,\"policyVersion\":\"v1\",\"channel\":\"MOBILE\"}")
      grep -q '"version": "3"' <<<"$out" || rc=1
      [ "$(psql_run "select count(*) from citizen_consent c join citizen_profile p on p.id=c.citizen_id where p.account_ref='$acct'")" = "2" ] || rc=1
      psql_run "delete from idempotency_record where scope_key='$acct'; delete from outbox_event where aggregate_ref='$acct'; delete from citizen_consent where citizen_id in (select id from citizen_profile where account_ref='$acct'); delete from citizen_profile where account_ref='$acct'" >/dev/null
      return $rc
    }
    check "citizen-profile-svc gRPC UpdateMyConsent: grant, replay, no-op, revoke appends history" retry 3 consent_flow
  else
    log_warn "docker CLI missing: gRPC functional check NOT_RUN"
  fi
  # Logs must reach Loki through the Collector (OTLP logs; services never talk to Loki).
  for svc in identity-svc config-svc citizen-profile-svc; do
    loki_has() { curl -fsS -G "http://127.0.0.1:${LOKI_PORT:-13100}/loki/api/v1/query_range" --data-urlencode "query={service_name=\"$svc\"}" --data-urlencode limit=1 | grep -q '"values":\[\['; }
    check "loki has logs of $svc" retry 30 loki_has
  done
  # Traces must reach Tempo through the Collector (services never talk to a backend).
  if command -v docker >/dev/null 2>&1 && [ -n "${NOTIFICATION_GRPC_SERVICE_TOKEN:-}" ]; then
    notif_flow() {
      local rid ev cmd out ncall
      rid=$(cat /proc/sys/kernel/random/uuid); ev=$(cat /proc/sys/kernel/random/uuid); cmd=$(cat /proc/sys/kernel/random/uuid)
      ncall() { docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto notification/v1/notification_service.proto -H "authorization: Bearer ${NOTIFICATION_GRPC_SERVICE_TOKEN}" -d "$2" \
        "127.0.0.1:${grpc[notification]}" "sumak.notification.v1.NotificationService/$1" 2>&1; }
      local body="{\"templateCode\":\"INCIDENT_STATUS_CHANGED\",\"recipientRef\":\"$rid\",\"eventRef\":\"$ev\",\"commandId\":\"$cmd\",\"allowedVariables\":{\"occurred_at\":\"2026-01-01T00:00:00Z\",\"status\":\"ACCEPTED\"}}"
      out=$(ncall RequestNotification "$body"); grep -q '"status": "CREATED"' <<<"$out" || return 1
      out=$(ncall RequestNotification "$body"); grep -q 'DUPLICATE' <<<"$out" || return 1
      out=$(ncall MyNotifications "{\"recipientRef\":\"$rid\",\"unreadOnly\":true}")
      grep -q 'ACCEPTED' <<<"$out" || return 1
      local nid; nid=$(grep -o '"notificationId": "[^"]*"' <<<"$out" | head -1 | cut -d'"' -f4)
      ncall MarkNotificationRead "{\"recipientRef\":\"$rid\",\"notificationId\":\"$nid\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\"}" | grep -q readAt || return 1
      ncall CountUnread "{\"recipientRef\":\"$rid\"}" | grep -q '"count"' && return 1
      return 0
    }
    check "notification-svc gRPC inbox: request, dedupe, list, mark read, unread count 0" retry 3 notif_flow
  fi
  # Keycloak login -> notification-svc poller -> n8n -> Telegram stub (SCRUM-204). Needs the realm demo users
  # (demo-ciudadano-1/2) and, to count as delivered, a LinkTelegramDestination capability on notification-svc.
  stub="http://127.0.0.1:${TELEGRAM_STUB_PORT:-18081}"
  stub_calls() { curl -fsS "$stub/calls" 2>/dev/null | grep -o '"chat_id"' | wc -l; }
  grpc_notification() { # $1 = method, $2 = JSON body
    docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
      -proto notification/v1/notification_service.proto -H "authorization: Bearer ${NOTIFICATION_GRPC_SERVICE_TOKEN}" -d "$2" \
      "127.0.0.1:${grpc[notification]}" "sumak.notification.v1.NotificationService/$1" 2>&1
  }
  # Capability probe: the RPC exists in the contract, the running image may not implement it yet.
  has_link_rpc() {
    local out probe; probe=$(cat /proc/sys/kernel/random/uuid)
    out=$(grpc_notification LinkTelegramDestination "{\"recipientRef\":\"$probe\",\"phoneE164\":\"+593999000000\",\"chatId\":\"100000001\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\"}")
    grpc_notification UnlinkTelegramDestination "{\"recipientRef\":\"$probe\"}" >/dev/null
    ! grep -Eq 'Unimplemented|Method not found|unknown method' <<<"$out"
  }
  if running keycloak && running telegram-stub && [ -z "${TELEGRAM_API_BASE_URL:-}" ] && command -v docker >/dev/null 2>&1 && [ -n "${NOTIFICATION_GRPC_SERVICE_TOKEN:-}" ]; then
    before=$(stub_calls)
    kc_login() {
      curl -fsS -X POST "http://127.0.0.1:${KEYCLOAK_PORT:-18080}/realms/sumak-dev/protocol/openid-connect/token" \
        -d grant_type=password -d client_id=sumak-local-cli -d username=9999999901 \
        --data-urlencode "password=${DEMO_USER_PASSWORD:-local-demo-password}" | grep -q '"access_token"'
    }
    check "keycloak demo citizen can log in (token endpoint)" retry 5 kc_login
    if has_link_rpc; then
      # (1) Kafka domain event -> IN_APP + Telegram to the linked chat of that recipient only.
      telegram_routing() {
        local rid chat ev out; rid=$(cat /proc/sys/kernel/random/uuid); chat="4242$(date +%s)"
        out=$(grpc_notification LinkTelegramDestination "{\"recipientRef\":\"$rid\",\"phoneE164\":\"+593999000001\",\"chatId\":\"$chat\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\"}")
        grep -Eq 'LINKED|UNCHANGED' <<<"$out" || return 1
        ev="{\"eventId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"eventType\":\"AccountSuspended\",\"schemaVersion\":1,\"producer\":\"identity-svc\",\"aggregateType\":\"identity\",\"aggregateRef\":\"$rid\",\"aggregateVersion\":\"1\",\"occurredAt\":\"$(date -u +%Y-%m-%dT%H:%M:%SZ)\",\"environment\":\"dev\",\"audience\":\"restricted\",\"payload\":{\"accountRef\":\"$rid\",\"channel\":\"STAFF\",\"status\":\"SUSPENDED\",\"version\":\"1\"}}"
        echo "$ev" | "${DC[@]}" exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic dev.sumak.identity.restricted.v1 >/dev/null 2>&1
        local ok_chat=1
        for _ in $(seq 20); do curl -fsS "$stub/calls" 2>/dev/null | grep -q "\"chat_id\":\"$chat\"" && { ok_chat=0; break; }; sleep 2; done
        grpc_notification MyNotifications "{\"recipientRef\":\"$rid\",\"first\":5}" | grep -q 'ACCOUNT_SUSPENDED' || ok_chat=1
        grpc_notification UnlinkTelegramDestination "{\"recipientRef\":\"$rid\"}" >/dev/null
        return $ok_chat
      }
      check "kafka event -> inbox + Telegram to the linked chat" telegram_routing
      # (1b) "Connect with Telegram": CreateTelegramLink -> the user's /start <token> (simulated: the stub cannot push
      # inbound updates, so the signed call n8n makes is replayed with curl) -> welcome -> domain event reaches that chat.
      link_url="http://127.0.0.1:${NOTIFICATION_LINK_PORT:-18105}/internal/telegram/link"
      link_post() { # $1 = body, $2 = signing key (default: the configured one)
        local sig; sig="v1=$(printf '%s' "$1" | openssl dgst -sha256 -hmac "${2:-$SUMAK_TELEGRAM_LINK_HMAC_KEY}" -hex | sed 's/^.* //')"
        curl -sS -o /dev/null -w '%{http_code}' -X POST -H 'content-type: application/json' \
          -H "X-Sumak-Credential: ${SUMAK_TELEGRAM_LINK_CREDENTIAL}" -H "X-Sumak-Signature: $sig" -d "$1" "$link_url"
      }
      connect_flow() {
        local rid chat out token body ev
        rid=$(cat /proc/sys/kernel/random/uuid); chat="7373$(date +%s)"
        out=$(grpc_notification CreateTelegramLink "{\"recipientRef\":\"$rid\",\"displayName\":\"Ana Smoke\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\"}")
        grep -Eq '"deepLink": "https://t.me/[A-Za-z0-9_]+\?start=[A-Za-z0-9_-]{32,64}"' <<<"$out" || return 1
        token=$(grep -o 'start=[A-Za-z0-9_-]*' <<<"$out" | head -1 | cut -d= -f2)
        body="{\"token\":\"$token\",\"chatId\":\"$chat\"}"
        [ "$(link_post "$body" wrong-key)" = 401 ] || return 1
        [ "$(link_post "$body")" = 200 ] || return 1
        [ "$(link_post "$body")" = 200 ] || return 1            # same chat retrying is idempotent
        [ "$(link_post "{\"token\":\"$token\",\"chatId\":\"$((chat + 1))\"}")" = 404 ] || return 1   # another chat: generic 404
        local welcomed=1
        for _ in $(seq 20); do curl -fsS "$stub/calls" 2>/dev/null | grep -q "\"chat_id\":\"$chat\",\"text\":\"Hola Ana Smoke, te saluda Sumak" && { welcomed=0; break; }; sleep 2; done
        [ "$welcomed" = 0 ] || return 1
        ev="{\"eventId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"eventType\":\"AccountSuspended\",\"schemaVersion\":1,\"producer\":\"identity-svc\",\"aggregateType\":\"identity\",\"aggregateRef\":\"$rid\",\"aggregateVersion\":\"1\",\"occurredAt\":\"$(date -u +%Y-%m-%dT%H:%M:%SZ)\",\"environment\":\"dev\",\"audience\":\"restricted\",\"payload\":{\"accountRef\":\"$rid\",\"channel\":\"STAFF\",\"status\":\"SUSPENDED\",\"version\":\"1\"}}"
        echo "$ev" | "${DC[@]}" exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic dev.sumak.identity.restricted.v1 >/dev/null 2>&1
        local delivered=1
        for _ in $(seq 20); do curl -fsS "$stub/calls" 2>/dev/null | grep -q "\"chat_id\":\"$chat\",\"text\":\"[^\"]*Tu cuenta SUMAK fue suspendida" && { delivered=0; break; }; sleep 2; done
        grpc_notification UnlinkTelegramDestination "{\"recipientRef\":\"$rid\"}" >/dev/null
        return $delivered
      }
      check "connect with Telegram: link, signed completion, welcome, then domain event to the same chat" connect_flow
      # (2) Keycloak login of a demo user whose Keycloak id is linked to a chat -> poller -> Telegram.
      login_notifies() {
        local tok sub chat; chat="9191$(date +%s)"
        tok=$(curl -fsS -X POST "http://127.0.0.1:${KEYCLOAK_PORT:-18080}/realms/sumak-dev/protocol/openid-connect/token" \
          -d grant_type=password -d client_id=sumak-local-cli -d username=demo-ciudadano-2 \
          --data-urlencode "password=${DEMO_USER_PASSWORD:-local-demo-password}") || return 1
        sub=$(jwt_claim "$(grep -o '"access_token":"[^"]*"' <<<"$tok" | cut -d'"' -f4)" sub)
        [ -n "$sub" ] || return 1
        grpc_notification LinkTelegramDestination "{\"recipientRef\":\"$sub\",\"phoneE164\":\"+593999000002\",\"chatId\":\"$chat\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\"}" | grep -Eq 'LINKED|UNCHANGED' || return 1
        # The token above predates the link; log in again so the event is newer than the destination.
        curl -fsS -X POST "http://127.0.0.1:${KEYCLOAK_PORT:-18080}/realms/sumak-dev/protocol/openid-connect/token" \
          -d grant_type=password -d client_id=sumak-local-cli -d username=demo-ciudadano-2 \
          --data-urlencode "password=${DEMO_USER_PASSWORD:-local-demo-password}" >/dev/null || return 1
        local ok_chat=1
        for _ in $(seq 20); do curl -fsS "$stub/calls" 2>/dev/null | grep -q "\"chat_id\":\"$chat\"" && { ok_chat=0; break; }; sleep 2; done
        grpc_notification UnlinkTelegramDestination "{\"recipientRef\":\"$sub\"}" >/dev/null
        return $ok_chat
      }
      check "keycloak login -> poller -> Telegram to the user's linked chat" login_notifies
      # (3) SCRUM-261: the demo administrator's session replaced by a newer sign-in -> notice on the linked chat.
      session_replaced_notifies() {
        local chat sub rc=1; chat="8181$(date +%s)"
        # shellcheck source=lib/pkce_session.sh
        source lib/pkce_session.sh
        sub="$SESSION_ADMIN_USER_ID"
        local d; d=$(mktemp -d) || return 1
        admin_clear_sessions || return 1
        grpc_notification LinkTelegramDestination "{\"recipientRef\":\"$sub\",\"phoneE164\":\"+593999000003\",\"chatId\":\"$chat\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\"}" | grep -Eq 'LINKED|UNCHANGED' || return 1
        if pkce_login "$d/a" && [ "$PKCE_STATE" = code ] && pkce_login "$d/b" && [ "$PKCE_STATE" = confirm ] \
           && pkce_answer "$d/b" continue && [ "$PKCE_STATE" = code ]; then
          for _ in $(seq 20); do
            curl -fsS "$stub/calls" 2>/dev/null | grep -q "\"chat_id\":\"$chat\",\"text\":\"[^\"]*Tu sesi.n se cerr. porque iniciaste sesi.n en otro dispositivo" && { rc=0; break; }
            sleep 2
          done
        fi
        grpc_notification UnlinkTelegramDestination "{\"recipientRef\":\"$sub\"}" >/dev/null
        admin_clear_sessions || true
        find "$d" -type f -delete; rmdir "$d"
        return $rc
      }
      check "keycloak replaced admin session -> poller -> Telegram notice (SCRUM-261)" session_replaced_notifies
    else
      log_warn "SKIP login->Telegram delivery and routing checks: notification-svc has no LinkTelegramDestination yet"
    fi
  fi
  # notification-svc has no background work (no consumer/relay), so it emits spans only on gRPC calls: not required here.
  for svc in identity-svc config-svc citizen-profile-svc; do
    tempo_has() { curl -fsS -G "http://127.0.0.1:${TEMPO_PORT:-13200}/api/search" --data-urlencode "tags=service.name=$svc" --data-urlencode limit=1 | grep -q '"traceID"'; }
    check "tempo has traces of $svc" retry 30 tempo_has
  done
fi

# SCRUM-341: citizen incident flow through bff-admin (GraphQL) -> incident-svc -> Kafka -> geo-svc -> back,
# then the citizen notification. Synthetic point inside the seeded territory; the token and the point are not printed.
if running incident-svc && running geo-svc; then
  check "incident-svc /health/ready 200" curl -fsS "http://127.0.0.1:${INCIDENT_HTTP_PORT:-18107}/health/ready"
  check "geo-svc /health/ready 200" curl -fsS "http://127.0.0.1:${GEO_HTTP_PORT:-18108}/health/ready"
  spatial_db() { "${DC[@]}" exec -T -e PGPASSWORD="$1" postgres psql -h 127.0.0.1 -U "$2" -d "$3" -tAc "$4"; }
  check "incident migrations applied" spatial_db "$INCIDENT_RUNTIME_PASSWORD" incident_runtime sumak_incident_write 'select 1 from flyway_schema_history where success limit 1'
  check "geo migrations applied" spatial_db "$GEO_RUNTIME_PASSWORD" geo_runtime sumak_geo 'select 1 from flyway_schema_history where success limit 1'
  for pair in "incident_runtime:$INCIDENT_RUNTIME_PASSWORD:sumak_geo" "geo_runtime:$GEO_RUNTIME_PASSWORD:sumak_incident_write"; do
    IFS=: read -r role pw other <<<"$pair"
    if spatial_db "$pw" "$role" "$other" 'select 1' >/dev/null 2>&1; then bad "postgres $role must NOT connect to $other"; else ok "postgres $role denied on $other"; fi
  done
  if running bff-admin && running keycloak; then
    citizen_token=$(curl -fsS -X POST "http://127.0.0.1:${KEYCLOAK_PORT:-18080}/realms/sumak-dev/protocol/openid-connect/token" \
      -H "host: localhost:${KEYCLOAK_PORT:-18080}" -d grant_type=password -d client_id=sumak-dev-cli -d username=9999999901 \
      --data-urlencode "password=${DEMO_USER_PASSWORD:-local-demo-password}" | grep -o '"access_token":"[^"]*"' | cut -d'"' -f4)
    gql() { # $1 = JSON request body; the token goes through stdin, not argv
      printf 'header = "authorization: Bearer %s"\n' "$citizen_token" |
        curl -fsS -K - -H 'content-type: application/json' -d "$1" "http://127.0.0.1:${BFF_ADMIN_HTTP_PORT:-18106}/graphql"
    }
    parishes_listed() { gql '{"query":"{ parishes { name } }"}' | grep -q '"name"'; }
    check "bff-admin parishes from geo-svc" retry 5 parishes_listed
    incident_id=""
    report_incident() {
      local body out
      body="{\"query\":\"mutation(\$i: ReportIncidentInput!) { reportIncident(input: \$i) { incidentId } }\",\"variables\":{\"i\":{\"category\":\"ROADS\",\"summary\":\"Smoke incident\",\"description\":\"Synthetic smoke report\",\"geo\":{\"latitude\":0.05,\"longitude\":-78.275,\"accuracyMeters\":10},\"clientOperationId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\"}}}"
      out=$(gql "$body") || return 1
      incident_id=$(grep -o '"incidentId":"[^"]*"' <<<"$out" | cut -d'"' -f4)
      [ -n "$incident_id" ]
    }
    if report_incident; then
      ok "bff-admin reportIncident accepted"
      validated() { gql "{\"query\":\"{ incident(incidentId: \\\"$incident_id\\\") { status } }\"}" | grep -q '"status":"PENDING"'; }
      check "incident VALIDATING -> PENDING (Kafka round trip with geo-svc)" retry 30 validated
      if declare -F grpc_notification >/dev/null && command -v docker >/dev/null 2>&1; then
        citizen_sub=$(jwt_claim "$citizen_token" sub)
        notified() { local out; out=$(grpc_notification MyNotifications "{\"recipientRef\":\"$citizen_sub\",\"first\":5}"); grep -q 'INCIDENT_STATUS_CHANGED' <<<"$out"; }
        check "notification-svc inbox has the incident status notice" retry 15 notified
      else
        log_warn "docker CLI or notification helper missing: incident notification check NOT_RUN"
      fi
    else
      bad "bff-admin reportIncident"
    fi
    unset citizen_token
  else
    log_warn "bff-admin or keycloak not running: incident flow check NOT_RUN"
  fi
fi

# SCRUM-396: registry-svc (voter roll). Synthetic document only; the answer for an unknown subject must be DENY (fail closed),
# which also proves the pepper was read from LocalStack Secrets Manager (PENDING would mean key custody failed).
if running registry-svc; then
  check "registry-svc /health/ready 200" curl -fsS "http://127.0.0.1:${REGISTRY_HTTP_PORT:-18112}/health/ready"
  check "registry-svc /health/live 200" curl -fsS "http://127.0.0.1:${REGISTRY_HTTP_PORT:-18112}/health/live"
  check "registry-svc gRPC port open" bash -c "exec 3<>/dev/tcp/127.0.0.1/${REGISTRY_GRPC_HOST_PORT:-19112}"
  registry_db() { "${DC[@]}" exec -T -e PGPASSWORD="$REGISTRY_RUNTIME_PASSWORD" postgres psql -h 127.0.0.1 -U registry_runtime -d "$1" -tAc "$2"; }
  check "registry migrations applied (flyway_schema_history)" registry_db sumak_registry 'select 1 from flyway_schema_history where success limit 1'
  for other in sumak_identity sumak_config sumak_media; do
    if registry_db "$other" 'select 1' >/dev/null 2>&1; then bad "postgres registry_runtime must NOT connect to $other"; else ok "postgres registry_runtime denied on $other"; fi
  done
  if command -v docker >/dev/null 2>&1; then
    grpcurl_image="${GRPCURL_IMAGE:-fullstorydev/grpcurl:latest}"; proto_root="$(cd ../.. && pwd)/contracts/protobuf"
    registry_check() { # $1 = authorization header value or empty
      local hdr=(); [ -n "$1" ] && hdr=(-H "authorization: $1")
      docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto registry/v1/registry_service.proto "${hdr[@]}" \
        -d "{\"context\":{\"requestId\":\"smoke-$(date +%s)\"},\"document\":\"SMOKE0000001\",\"purpose\":\"REGISTRATION\",\"ruleRef\":\"$(cat /proc/sys/kernel/random/uuid)\",\"proofRef\":\"smoke-proof\",\"requestKey\":\"$(cat /proc/sys/kernel/random/uuid)\"}" \
        "127.0.0.1:${REGISTRY_GRPC_HOST_PORT:-19112}" sumak.registry.v1.RegistryEligibility/CheckEligibility 2>&1
    }
    registry_deny() { local out; out=$(registry_check "Bearer ${REGISTRY_GRPC_SERVICE_TOKEN}"); grep -q '"decision": "DENY"' <<<"$out"; }
    registry_anon() { local out; out=$(registry_check ""); grep -q 'Unauthenticated' <<<"$out"; }
    check "registry-svc gRPC CheckEligibility answers DENY for an unknown document" retry 5 registry_deny
    check "registry-svc gRPC CheckEligibility without credential is Unauthenticated" retry 3 registry_anon
  else
    log_warn "docker CLI missing: registry gRPC functional check NOT_RUN"
  fi
fi

# SCRUM-400: vote-eligibility-svc. Synthetic process only; the service credential is a local-only value.
if running vote-eligibility-svc; then
  check "vote-eligibility-svc /health/ready 200" curl -fsS "http://127.0.0.1:${VOTE_ELIGIBILITY_HTTP_PORT:-18113}/health/ready"
  check "vote-eligibility-svc /health/live 200" curl -fsS "http://127.0.0.1:${VOTE_ELIGIBILITY_HTTP_PORT:-18113}/health/live"
  check "vote-eligibility-svc gRPC port open" bash -c "exec 3<>/dev/tcp/127.0.0.1/${VOTE_ELIGIBILITY_GRPC_HOST_PORT:-19113}"
  vote_eligibility_db() { "${DC[@]}" exec -T -e PGPASSWORD="$VOTE_ELIGIBILITY_RUNTIME_PASSWORD" postgres psql -h 127.0.0.1 -U vote_eligibility_runtime -d "$1" -tAc "$2"; }
  check "vote-eligibility migrations applied (flyway_schema_history)" vote_eligibility_db sumak_vote_eligibility 'select 1 from flyway_schema_history where success limit 1'
  for other in sumak_identity sumak_config sumak_registry; do
    if vote_eligibility_db "$other" 'select 1' >/dev/null 2>&1; then bad "postgres vote_eligibility_runtime must NOT connect to $other"; else ok "postgres vote_eligibility_runtime denied on $other"; fi
  done
  if command -v docker >/dev/null 2>&1; then
    grpcurl_image="${GRPCURL_IMAGE:-fullstorydev/grpcurl:latest}"; proto_root="$(cd ../.. && pwd)/contracts/protobuf"
    vote_eligibility_create() { # $1 = authorization header value or empty
      local hdr=(); [ -n "$1" ] && hdr=(-H "authorization: $1")
      docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto voteeligibility/v1/vote_eligibility_service.proto "${hdr[@]}" \
        -d "{\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"title\":\"Smoke vote process\",\"opensAt\":\"2030-01-01T00:00:00Z\",\"closesAt\":\"2030-01-02T00:00:00Z\",\"ruleRef\":\"$(cat /proc/sys/kernel/random/uuid)\",\"protocolVersion\":\"v1\",\"options\":[{\"programRef\":\"$(cat /proc/sys/kernel/random/uuid)\",\"displayLabel\":\"Smoke option\"}]}" \
        "127.0.0.1:${VOTE_ELIGIBILITY_GRPC_HOST_PORT:-19113}" sumak.voteeligibility.v1.VoteProcessAdmin/CreateVoteProcess 2>&1
    }
    vote_eligibility_ok() { local out; out=$(vote_eligibility_create "Bearer ${VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN}"); grep -q '"status": "DRAFT"' <<<"$out"; }
    vote_eligibility_anon() { local out; out=$(vote_eligibility_create ""); grep -q 'Unauthenticated' <<<"$out"; }
    check "vote-eligibility-svc gRPC VoteProcessAdmin/CreateVoteProcess creates a DRAFT process" retry 5 vote_eligibility_ok
    check "vote-eligibility-svc gRPC VoteProcessAdmin/CreateVoteProcess without credential is Unauthenticated" retry 3 vote_eligibility_anon
  else
    log_warn "docker CLI missing: vote-eligibility gRPC functional check NOT_RUN"
  fi
fi

# SCRUM-440: engagement-svc (administrator-authored news). Health, owned database and seed rows only; the content
# operations go through bff-admin and need an administrator token.
if running engagement-svc; then
  check "engagement-svc /health/ready 200" curl -fsS "http://127.0.0.1:${ENGAGEMENT_HTTP_PORT:-18116}/health/ready"
  check "engagement-svc /health/live 200" curl -fsS "http://127.0.0.1:${ENGAGEMENT_HTTP_PORT:-18116}/health/live"
  check "engagement-svc gRPC port open" bash -c "exec 3<>/dev/tcp/127.0.0.1/${ENGAGEMENT_GRPC_HOST_PORT:-19116}"
  engagement_db() { "${DC[@]}" exec -T -e PGPASSWORD="$ENGAGEMENT_RUNTIME_PASSWORD" postgres psql -h 127.0.0.1 -U engagement_runtime -d "$1" -tAc "$2"; }
  check "engagement migrations applied (flyway_schema_history)" engagement_db sumak_engagement 'select 1 from flyway_schema_history where success limit 1'
  for other in sumak_identity sumak_config sumak_registry; do
    if engagement_db "$other" 'select 1' >/dev/null 2>&1; then bad "postgres engagement_runtime must NOT connect to $other"; else ok "postgres engagement_runtime denied on $other"; fi
  done
fi

# SCRUM-404: vote-ballot-svc (the urna). Synthetic snapshot only; the service credential is a local-only value.
if running vote-ballot-svc; then
  check "vote-ballot-svc /health/ready 200" curl -fsS "http://127.0.0.1:${VOTE_BALLOT_HTTP_PORT:-18114}/health/ready"
  check "vote-ballot-svc /health/live 200" curl -fsS "http://127.0.0.1:${VOTE_BALLOT_HTTP_PORT:-18114}/health/live"
  check "vote-ballot-svc gRPC port open" bash -c "exec 3<>/dev/tcp/127.0.0.1/${VOTE_BALLOT_GRPC_HOST_PORT:-19114}"
  vote_ballot_db() { "${DC[@]}" exec -T -e PGPASSWORD="$BALLOT_RUNTIME_PASSWORD" postgres psql -h 127.0.0.1 -U ballot_runtime -d "$1" -tAc "$2"; }
  check "vote-ballot migrations applied (flyway_schema_history)" vote_ballot_db sumak_vote_ballot 'select 1 from flyway_schema_history where success limit 1'
  for other in sumak_identity sumak_config sumak_registry; do
    if vote_ballot_db "$other" 'select 1' >/dev/null 2>&1; then bad "postgres ballot_runtime must NOT connect to $other"; else ok "postgres ballot_runtime denied on $other"; fi
  done
  if command -v docker >/dev/null 2>&1; then
    grpcurl_image="${GRPCURL_IMAGE:-fullstorydev/grpcurl:latest}"; proto_root="$(cd ../.. && pwd)/contracts/protobuf"
    vote_ballot_install() { # $1 = authorization header value or empty
      local hdr=(); [ -n "$1" ] && hdr=(-H "authorization: $1")
      docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto ballot/v1/ballot_service.proto "${hdr[@]}" \
        -d "{\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"processRef\":\"$(cat /proc/sys/kernel/random/uuid)\",\"signedSnapshot\":\"c21va2Utc2lnbmVk\",\"snapshotHash\":\"$(printf '%064d' 0 | tr 0 a)\",\"options\":[{\"optionRef\":\"$(cat /proc/sys/kernel/random/uuid)\"}],\"publicKey\":\"c21va2Uta2V5\",\"opensAt\":\"2030-01-01T00:00:00Z\",\"closesAt\":\"2030-01-02T00:00:00Z\",\"protocolVersion\":\"v1\",\"ruleVersion\":\"1\"}" \
        "127.0.0.1:${VOTE_BALLOT_GRPC_HOST_PORT:-19114}" sumak.ballot.v1.VoteBallot/InstallBallotSnapshot 2>&1
    }
    vote_ballot_ok() { local out; out=$(vote_ballot_install "Bearer ${BALLOT_GRPC_SERVICE_TOKEN}"); grep -q '"accepted": true' <<<"$out"; }
    vote_ballot_anon() { local out; out=$(vote_ballot_install ""); grep -q 'Unauthenticated' <<<"$out"; }
    check "vote-ballot-svc gRPC sumak.ballot.v1.VoteBallot/InstallBallotSnapshot installs a READY snapshot" retry 5 vote_ballot_ok
    check "vote-ballot-svc gRPC sumak.ballot.v1.VoteBallot/InstallBallotSnapshot without credential is Unauthenticated" retry 3 vote_ballot_anon
    # SCRUM-409: SealBallotSet. The installed process closes in 2030, so a seal now must be refused (deadline); no real set is ever sealed here.
    vote_ballot_seal() { # $1 = authorization header value or empty, $2 = process ref
      local hdr=(); [ -n "$1" ] && hdr=(-H "authorization: $1")
      docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto ballot/v1/ballot_service.proto "${hdr[@]}" \
        -d "{\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"processRef\":\"$2\",\"snapshotHash\":\"$(printf '%064d' 0 | tr 0 a)\"}" \
        "127.0.0.1:${VOTE_BALLOT_GRPC_HOST_PORT:-19114}" sumak.ballot.v1.VoteBallot/SealBallotSet 2>&1
    }
    vote_ballot_seal_early() {
      local process out; process=$(cat /proc/sys/kernel/random/uuid)
      docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto ballot/v1/ballot_service.proto -H "authorization: Bearer ${BALLOT_GRPC_SERVICE_TOKEN}" \
        -d "{\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"processRef\":\"$process\",\"signedSnapshot\":\"c21va2Utc2lnbmVk\",\"snapshotHash\":\"$(printf '%064d' 0 | tr 0 a)\",\"options\":[{\"optionRef\":\"$(cat /proc/sys/kernel/random/uuid)\"}],\"publicKey\":\"c21va2Uta2V5\",\"opensAt\":\"2030-01-01T00:00:00Z\",\"closesAt\":\"2030-01-02T00:00:00Z\",\"protocolVersion\":\"v1\",\"ruleVersion\":\"1\"}" \
        "127.0.0.1:${VOTE_BALLOT_GRPC_HOST_PORT:-19114}" sumak.ballot.v1.VoteBallot/InstallBallotSnapshot >/dev/null 2>&1 || return 1
      out=$(vote_ballot_seal "Bearer ${BALLOT_GRPC_SERVICE_TOKEN}" "$process"); grep -q 'BALLOT_SET_NOT_CLOSED' <<<"$out"
    }
    vote_ballot_seal_unknown() { local out; out=$(vote_ballot_seal "Bearer ${BALLOT_GRPC_SERVICE_TOKEN}" "$(cat /proc/sys/kernel/random/uuid)"); grep -q 'PROCESS_NOT_FOUND' <<<"$out"; }
    vote_ballot_seal_anon() { local out; out=$(vote_ballot_seal "" "$(cat /proc/sys/kernel/random/uuid)"); grep -q 'Unauthenticated' <<<"$out"; }
    check "vote-ballot-svc gRPC sumak.ballot.v1.VoteBallot/SealBallotSet before the deadline is refused (BALLOT_SET_NOT_CLOSED)" retry 3 vote_ballot_seal_early
    check "vote-ballot-svc gRPC sumak.ballot.v1.VoteBallot/SealBallotSet unknown process is NOT_FOUND" retry 3 vote_ballot_seal_unknown
    check "vote-ballot-svc gRPC sumak.ballot.v1.VoteBallot/SealBallotSet without credential is Unauthenticated" retry 3 vote_ballot_seal_anon
  else
    log_warn "docker CLI missing: vote-ballot gRPC functional check NOT_RUN"
  fi
fi

# SCRUM-404: vote-tally-svc. Synthetic run only; the service credential is a local-only value.
if running vote-tally-svc; then
  check "vote-tally-svc /health/ready 200" curl -fsS "http://127.0.0.1:${VOTE_TALLY_HTTP_PORT:-18115}/health/ready"
  check "vote-tally-svc /health/live 200" curl -fsS "http://127.0.0.1:${VOTE_TALLY_HTTP_PORT:-18115}/health/live"
  check "vote-tally-svc gRPC port open" bash -c "exec 3<>/dev/tcp/127.0.0.1/${VOTE_TALLY_GRPC_HOST_PORT:-19115}"
  vote_tally_db() { "${DC[@]}" exec -T -e PGPASSWORD="$VOTE_TALLY_RUNTIME_PASSWORD" postgres psql -h 127.0.0.1 -U vote_tally_runtime -d "$1" -tAc "$2"; }
  check "vote-tally migrations applied (flyway_schema_history)" vote_tally_db sumak_vote_tally 'select 1 from flyway_schema_history where success limit 1'
  for other in sumak_identity sumak_config sumak_registry; do
    if vote_tally_db "$other" 'select 1' >/dev/null 2>&1; then bad "postgres vote_tally_runtime must NOT connect to $other"; else ok "postgres vote_tally_runtime denied on $other"; fi
  done
  if command -v docker >/dev/null 2>&1; then
    grpcurl_image="${GRPCURL_IMAGE:-fullstorydev/grpcurl:latest}"; proto_root="$(cd ../.. && pwd)/contracts/protobuf"
    vote_tally_register() { # $1 = authorization header value or empty
      local hdr=(); [ -n "$1" ] && hdr=(-H "authorization: $1")
      docker run --rm --network host -v "$proto_root:/protos:ro" "$grpcurl_image" -plaintext -import-path /protos \
        -proto votetally/v1/vote_tally_service.proto "${hdr[@]}" \
        -d "{\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",\"processRef\":\"$(cat /proc/sys/kernel/random/uuid)\",\"sealVersion\":1,\"inputSetHash\":\"$(printf '%064d' 0 | tr 0 b)\",\"algorithmVersion\":\"v1\"}" \
        "127.0.0.1:${VOTE_TALLY_GRPC_HOST_PORT:-19115}" sumak.votetally.v1.VoteTally/RegisterTallyRun 2>&1
    }
    vote_tally_ok() { local out; out=$(vote_tally_register "Bearer ${VOTE_TALLY_GRPC_SERVICE_TOKEN}"); grep -q '"status": "PENDING"' <<<"$out"; }
    vote_tally_anon() { local out; out=$(vote_tally_register ""); grep -q 'Unauthenticated' <<<"$out"; }
    check "vote-tally-svc gRPC sumak.votetally.v1.VoteTally/RegisterTallyRun creates a PENDING run" retry 5 vote_tally_ok
    check "vote-tally-svc gRPC sumak.votetally.v1.VoteTally/RegisterTallyRun without credential is Unauthenticated" retry 3 vote_tally_anon
  else
    log_warn "docker CLI missing: vote-tally gRPC functional check NOT_RUN"
  fi
fi

if running notification-svc; then
  # Persistent = still present in the last minute (the poller runs every few seconds); old lines from before a fix do not count.
  poller_unavailable() { "${DC[@]}" logs --since 60s notification-svc 2>&1 | grep -q 'KEYCLOAK_UNAVAILABLE'; }
  if poller_unavailable; then bad "notification poller logs KEYCLOAK_UNAVAILABLE (run keycloak-events-init, recreate notification-svc)"; else ok "notification poller has no KEYCLOAK_UNAVAILABLE"; fi
fi

if [ "$fail" -ne 0 ]; then log_error "smoke finished with failures" SMOKE_FAILED; exit 1; fi
log_info "smoke finished: all checks passed"
