#!/usr/bin/env bash
# Migrates and deploys identity-svc, config-svc, citizen-profile-svc or
# notification-svc to the private QA cluster.
# Requires: AWS_PROFILE for QA, KUBECONFIG reaching the private API (SSM port
# forwarding), jq, kubectl, helm, terraform output of the postgresql root in
# DB_HOST, and the ECR image digest. Secret values are never printed.
# config and notification: NOTIFY_WEBHOOK_URL enables the n8n sender. Its two
# secrets are read from the non-production n8n account (NOTIFY_AWS_PROFILE).
# citizen and notification need deploy_qa_platform.sh first (gRPC tokens, Kafka,
# RabbitMQ, Keycloak settings are read from its in-cluster Secrets).
set -euo pipefail

service="${1:?usage: deploy_qa_service.sh identity|config|citizen|notification sha256:<digest>}"
digest="${2:?missing image digest}"
: "${DB_HOST:?set DB_HOST to the private PostgreSQL endpoint}"

case "$service" in
  identity|config) release="$service-svc" ;;
  citizen) release=citizen-profile-svc ;;
  notification) release=notification-svc ;;
  *) echo "unknown service" >&2; exit 1 ;;
esac
[[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "digest must be sha256" >&2; exit 1; }
[[ "$(aws sts get-caller-identity --query Account --output text)" == 868979453998 ]] || {
  echo "not the QA account" >&2; exit 1; }

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
if [[ "$service" == identity ]]; then
  python3 "$root/scripts/qa/browser_edge.py" --check-origin
fi
namespace=sumak-qa
prefix="${service^^}"
image="868979453998.dkr.ecr.us-east-1.amazonaws.com/sumak/qa/$release@$digest"
url="jdbc:postgresql://$DB_HOST:5432/sumak_$service?sslmode=require"

if [[ "$service" == identity ]]; then
  # Require the original Secret, not a stale deployment copy or another HMAC key.
  gad_source="$(kubectl get secrets --namespace "$namespace" -o go-template='{{range .items}}{{if and (ne .metadata.name "identity-svc-db") .data.SUMAK_IDENTITY_GAD_REFERENCE_KEY}}{{.metadata.name}}{{"\n"}}{{end}}{{end}}')"
  [[ -n "$gad_source" && "$gad_source" != *$'\n'* ]] || {
    echo "expected one existing QA identity GAD reference Secret" >&2; exit 1; }
fi

kubectl create namespace "$namespace" --dry-run=client -o yaml | kubectl apply -f -

secret_value() {
  aws secretsmanager get-secret-value --secret-id "rds-core-qa/$service-$1" \
    --query SecretString --output text
}

# Builds a Secret manifest on stdin so no password reaches a command line.
apply_secret() {
  local name="$1" user_key="$2" password_key="$3" role="$4"
  secret_value "$role" | jq -Rn --arg name "$name" --arg ns "$namespace" \
    --arg uk "$user_key" --arg pk "$password_key" --arg user "${service}_$role" \
    '{apiVersion:"v1",kind:"Secret",metadata:{name:$name,namespace:$ns},
      type:"Opaque",stringData:{($uk):$user,($pk):input}}' |
    kubectl apply --server-side --force-conflicts -f - >/dev/null
  echo "secret/$name applied"
}

apply_secret "$release-db" "${prefix}_DB_USERNAME" "${prefix}_DB_PASSWORD" runtime

env_args=(--from-literal="${prefix}_DB_URL=$url"
  --from-literal=SUMAK_ENVIRONMENT=qa --from-literal=SUMAK_ENV=qa --from-literal=AWS_REGION=us-east-1)
# Keys copied from in-cluster Secrets into the service Secret (source:key:destination).
copy_keys=()
kafka_up=false
kubectl get deployment kafka --namespace "$namespace" >/dev/null 2>&1 && kafka_up=true
if [[ "$service" == identity ]]; then
  # The service runs without DDL rights; the migration Job owns the schema.
  env_args+=(--from-literal=SPRING_FLYWAY_ENABLED=false)
  copy_keys+=("$gad_source:SUMAK_IDENTITY_GAD_REFERENCE_KEY:SUMAK_IDENTITY_GAD_REFERENCE_KEY")
  migration_user_key=SPRING_FLYWAY_USER
  migration_password_key=SPRING_FLYWAY_PASSWORD
  migration_env='[{name: SPRING_FLYWAY_ENABLED, value: "true"},
    {name: SPRING_FLYWAY_INIT_SQLS, value: "SET ROLE identity_owner"},
    {name: SPRING_MAIN_WEB_APPLICATION_TYPE, value: none},
    {name: IDENTITY_GRPC_ENABLED, value: "false"},
    {name: IDENTITY_OUTBOX_RELAY_ENABLED, value: "false"}]'
elif [[ "$service" == config ]]; then
  migration_user_key=CONFIG_DB_MIGRATION_USERNAME
  migration_password_key=CONFIG_DB_MIGRATION_PASSWORD
  # A running relay would keep the one-off migration process alive.
  migration_env='[{name: SPRING_PROFILES_ACTIVE, value: migration},
    {name: CONFIG_OUTBOX_RELAY_ENABLED, value: "false"}]'
elif [[ "$service" == citizen ]]; then
  migration_user_key=CITIZEN_DB_MIGRATION_USERNAME
  migration_password_key=CITIZEN_DB_MIGRATION_PASSWORD
  migration_env='[{name: SPRING_PROFILES_ACTIVE, value: migration},
    {name: CITIZEN_OUTBOX_RELAY_ENABLED, value: "false"},
    {name: CITIZEN_KAFKA_ENABLED, value: "false"},
    {name: CITIZEN_GRPC_ENABLED, value: "false"}]'
  copy_keys+=(grpc-service-tokens:CITIZEN_GRPC_SERVICE_TOKEN:CITIZEN_GRPC_SERVICE_TOKEN)
  [[ "$kafka_up" == true ]] && env_args+=(--from-literal=CITIZEN_KAFKA_ENABLED=true)
else
  migration_user_key=NOTIFICATION_DB_MIGRATION_USERNAME
  migration_password_key=NOTIFICATION_DB_MIGRATION_PASSWORD
  # The one-off migration process must not start consumers, relays or pollers.
  migration_env='[{name: SPRING_PROFILES_ACTIVE, value: migration},
    {name: NOTIFICATION_GRPC_ENABLED, value: "false"},
    {name: NOTIFICATION_KAFKA_ENABLED, value: "false"},
    {name: NOTIFICATION_OUTBOX_RELAY_ENABLED, value: "false"},
    {name: NOTIFICATION_RABBIT_CONSUMER_ENABLED, value: "false"},
    {name: NOTIFICATION_KEYCLOAK_BASE_URL, value: ""},
    {name: NOTIFICATION_N8N_WEBHOOK_URL, value: ""}]'
  copy_keys+=(grpc-service-tokens:NOTIFICATION_GRPC_SERVICE_TOKEN:NOTIFICATION_GRPC_SERVICE_TOKEN)
  if kubectl get deployment rabbitmq --namespace "$namespace" >/dev/null 2>&1; then
    env_args+=(--from-literal="NOTIFICATION_RABBIT_HOST=rabbitmq.$namespace.svc.cluster.local"
      --from-literal=NOTIFICATION_RABBIT_VHOST=qa)
    copy_keys+=(rabbitmq-secrets:RABBITMQ_DEFAULT_USER:NOTIFICATION_RABBIT_USER
      rabbitmq-secrets:RABBITMQ_DEFAULT_PASS:NOTIFICATION_RABBIT_PASSWORD)
  fi
  if kubectl get secret keycloak-secrets --namespace "$namespace" >/dev/null 2>&1; then
    # Plain HTTP stays inside the cluster; the poller uses a master-realm user.
    env_args+=(--from-literal="NOTIFICATION_KEYCLOAK_BASE_URL=http://keycloak.$namespace.svc.cluster.local:8080"
      --from-literal=NOTIFICATION_KEYCLOAK_REALM=sumak-qa
      --from-literal=NOTIFICATION_KEYCLOAK_CLIENT_ID=notification-svc-events
      --from-literal=NOTIFICATION_KEYCLOAK_ALLOW_HTTP=true
      --from-literal=NOTIFICATION_KEYCLOAK_USER_NAME=notification-events
      --from-literal=NOTIFICATION_KEYCLOAK_USER_REALM=master)
    copy_keys+=(keycloak-secrets:NOTIFICATION_KEYCLOAK_CLIENT_SECRET:NOTIFICATION_KEYCLOAK_CLIENT_SECRET
      keycloak-secrets:NOTIFICATION_KEYCLOAK_USER_PASSWORD:NOTIFICATION_KEYCLOAK_USER_PASSWORD)
  fi
  # Topics carry the environment prefix; config-svc publishes without one.
  env_args+=(--from-literal=NOTIFICATION_KAFKA_TOPICS=qa.sumak.identity.restricted.v1,qa.sumak.citizen_profile.restricted.v1,sumak.config.configuration-rule-published.v1
    --from-literal=NOTIFICATION_KAFKA_DLQ_TOPIC=qa.sumak.notification.dlq.v1
    --from-literal=NOTIFICATION_OUTBOX_TOPIC=qa.sumak.notification.restricted.v1
    --from-literal=NOTIFICATION_TELEGRAM_BOT_USERNAME="${NOTIFICATION_TELEGRAM_BOT_USERNAME:-}")
fi
# The optional QA platform (deploy_qa_platform.sh) provides the broker and the
# demo OIDC issuer. Without it the relay stays off and every token is rejected.
if [[ "$kafka_up" == true ]]; then
  env_args+=(--from-literal="${prefix}_OUTBOX_RELAY_ENABLED=true"
    --from-literal="${prefix}_KAFKA_BOOTSTRAP_SERVERS=kafka.$namespace.svc.cluster.local:9092")
else
  # Consumers need a broker; the relay and consumers stay off without one.
  [[ "$service" == notification ]] && env_args+=(--from-literal=NOTIFICATION_KAFKA_ENABLED=false)
fi
if [[ "$service" == config ]]; then
  # Identity authorizes every Config call. Plaintext stays inside the cluster.
  env_args+=(--from-literal="CONFIG_IDENTITY_GRPC_TARGET=identity-svc.$namespace.svc.cluster.local:9090"
    --from-literal=CONFIG_IDENTITY_GRPC_ALLOW_PLAINTEXT=true)
  # Demo age range for UpdateAgeThresholds; no approved policy defines it.
  env_args+=(--from-literal=CONFIG_AGE_DEMO_MIN=1 --from-literal=CONFIG_AGE_DEMO_MAX=120)
fi
oidc=false
if [[ "$service" == identity ]] &&
  kubectl get secret keycloak-secrets --namespace "$namespace" >/dev/null 2>&1; then
  oidc=true
  keycloak="http://keycloak.$namespace.svc.cluster.local:8080"
  realm="$keycloak/realms/sumak-qa"
  env_args+=(--from-literal="IDENTITY_OIDC_ISSUER=$SUMAK_QA_WEB_ORIGIN/realms/sumak-qa"
    --from-literal=IDENTITY_OIDC_AUDIENCE=identity-svc
    --from-literal="IDENTITY_OIDC_JWKS_URI=$realm/protocol/openid-connect/certs"
    --from-literal=IDENTITY_OIDC_ALLOW_HTTP_JWKS=true
    --from-literal="IDENTITY_OIDC_ADMIN_REALM_URL=$keycloak/admin/realms/sumak-qa"
    --from-literal="IDENTITY_OIDC_ADMIN_TOKEN_URI=$realm/protocol/openid-connect/token"
    --from-literal=IDENTITY_OIDC_ADMIN_CLIENT_ID=identity-svc-admin
    --from-literal=IDENTITY_OIDC_ADMIN_ALLOW_HTTP=true)
fi
notify=false
if [[ ( "$service" == config || "$service" == notification ) && -n "${NOTIFY_WEBHOOK_URL:-}" ]]; then
  [[ "$NOTIFY_WEBHOOK_URL" == https://* ]] || { echo "webhook URL must be HTTPS" >&2; exit 1; }
  notify_profile="${NOTIFY_AWS_PROFILE:-sumak-dev-integration}"
  [[ "$(aws sts get-caller-identity --profile "$notify_profile" \
    --query Account --output text)" == 772355916718 ]] || {
    echo "not the non-production n8n account" >&2; exit 1; }
  notify=true
  if [[ "$service" == config ]]; then
    env_args+=(--from-literal=SUMAK_NOTIFY_WEBHOOK_ENABLED=true)
    webhook_keys=(SUMAK_NOTIFY_WEBHOOK_URL SUMAK_NOTIFY_WEBHOOK_CREDENTIAL SUMAK_NOTIFY_WEBHOOK_HMAC_KEY)
  else
    webhook_keys=(NOTIFICATION_N8N_WEBHOOK_URL NOTIFICATION_N8N_WEBHOOK_CREDENTIAL NOTIFICATION_N8N_WEBHOOK_HMAC_KEY)
  fi
fi
env_args+=(--from-literal="OTEL_SERVICE_NAME=$release"
  --from-literal=OTEL_TRACES_SAMPLER=parentbased_traceidratio --from-literal=OTEL_TRACES_SAMPLER_ARG=1.0
  --from-literal=OTEL_EXPORTER_OTLP_ENDPOINT=http://otel-collector:4317 --from-literal=OTEL_EXPORTER_OTLP_PROTOCOL=grpc)
kubectl create configmap "$release-env" --namespace "$namespace" "${env_args[@]}" \
  --dry-run=client -o yaml | kubectl apply -f -

if [[ "$oidc" == true ]]; then
  kubectl get secret keycloak-secrets --namespace "$namespace" -o json |
    jq '{stringData:{IDENTITY_OIDC_ADMIN_CLIENT_SECRET:(.data.IDENTITY_ADMIN_CLIENT_SECRET|@base64d)}}' |
    kubectl patch secret "$release-db" --namespace "$namespace" --patch-file /dev/stdin >/dev/null
fi

if [[ "$notify" == true ]]; then
  webhook_secret() {
    aws ssm get-parameter --profile "$notify_profile" --name "/sumak/qa/n8n/$1" \
      --with-decryption --query Parameter.Value --output text
  }
  jq -n --rawfile url <(printf '%s' "$NOTIFY_WEBHOOK_URL") \
    --rawfile credential <(webhook_secret webhook-credential) \
    --rawfile hmac <(webhook_secret webhook-hmac-key) \
    'def value: rtrimstr("\n") | if length == 0 then error("empty webhook setting") else @base64 end;
     {data:{($keys[0]):($url|value),
       ($keys[1]):($credential|value),
       ($keys[2]):($hmac|value)}}' --argjson keys "$(printf '%s\n' "${webhook_keys[@]}" | jq -Rn '[inputs]')" |
    kubectl patch secret "$release-db" --namespace "$namespace" --patch-file /dev/stdin >/dev/null
  echo "secret/$release-db webhook settings applied"
fi

# Values are copied between Secrets of this cluster only, through stdin.
for spec in "${copy_keys[@]}"; do
  IFS=: read -r source_secret source_key dest_key <<<"$spec"
  kubectl get secret "$source_secret" --namespace "$namespace" -o json |
    jq -e --arg k "$source_key" --arg d "$dest_key" \
      'if (.data[$k] | length) > 0 then {data:{($d):.data[$k]}} else error("missing source key") end' |
    kubectl patch secret "$release-db" --namespace "$namespace" --patch-file /dev/stdin >/dev/null
done

apply_secret "$release-db-migration" "$migration_user_key" "$migration_password_key" migration

job="$release-migration"
kubectl delete job "$job" --namespace "$namespace" --ignore-not-found --wait >/dev/null
kubectl apply -f - <<YAML
apiVersion: batch/v1
kind: Job
metadata: {name: $job, namespace: $namespace}
spec:
  backoffLimit: 0
  activeDeadlineSeconds: 300
  template:
    spec:
      restartPolicy: Never
      automountServiceAccountToken: false
      securityContext: {runAsNonRoot: true, seccompProfile: {type: RuntimeDefault}}
      containers:
        - name: migration
          image: $image
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            runAsUser: 10001
            capabilities: {drop: [ALL]}
          envFrom:
            - configMapRef: {name: $release-env}
            - secretRef: {name: $release-db}
            - secretRef: {name: $release-db-migration}
          env: $(tr -d '\n' <<<"$migration_env")
          volumeMounts: [{name: tmp, mountPath: /tmp}]
          resources:
            requests: {cpu: 100m, memory: 384Mi}
            limits: {cpu: "1", memory: 768Mi}
      volumes: [{name: tmp, emptyDir: {sizeLimit: 64Mi}}]
YAML
if ! kubectl wait --namespace "$namespace" --for=condition=complete "job/$job" --timeout=300s; then
  kubectl logs --namespace "$namespace" "job/$job" --tail=80 >&2
  exit 1
fi
kubectl logs --namespace "$namespace" "job/$job" --tail=15
# The migration credentials are not needed after the Job finishes.
kubectl delete secret "$release-db-migration" --namespace "$namespace" >/dev/null

helm upgrade "$release" "$root/infra/helm/service" --install --namespace "$namespace" \
  --values "$root/config/qa/$release-values.yaml" --set-string "image.digest=$digest" \
  --atomic --cleanup-on-fail --wait --timeout 10m --history-max 5
# Pods read the ConfigMap and Secret only at start.
kubectl rollout restart "deployment/$release" --namespace "$namespace"
kubectl rollout status "deployment/$release" --namespace "$namespace" --timeout=5m
