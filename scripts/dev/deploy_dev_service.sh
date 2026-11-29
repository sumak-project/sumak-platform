#!/usr/bin/env bash
# Migrates and deploys identity-svc or config-svc to the private cluster.
# Requires: AWS profile for the target account, KUBECONFIG reaching the private
# API (SSM port forwarding), jq, kubectl, helm, terraform output of the
# postgresql root in DB_HOST, and the ECR image digest. Secret values are never
# printed. config only: NOTIFY_WEBHOOK_URL enables the n8n sender. Its two
# secrets are read from a separate integration account (NOTIFY_AWS_PROFILE).
#
# Environment parametrization (defaults preserve DEV behavior):
#   SUMAK_ENV               environment name (default: dev; QA uses qa)
#   SUMAK_ACCOUNT_ID        required account ID (default DEV 632080579751)
#   SUMAK_REGION            AWS region (default us-east-1)
#   SUMAK_NAMESPACE         Kubernetes namespace (default sumak-$SUMAK_ENV)
#   SUMAK_PROFILE           AWS profile for secrets reads (default: AWS_PROFILE)
#   NOTIFY_AWS_PROFILE      integration profile for n8n secrets (DEV default)
#   NOTIFY_ACCOUNT_ID       integration account ID (DEV default 772355916718)
# Realm, Kafka, Keycloak, image registry, secret prefix and Helm values are
# derived from SUMAK_ENV; no DEV value leaks into another environment.
set -euo pipefail

service="${1:?usage: deploy_dev_service.sh identity|config sha256:<digest>}"
digest="${2:?missing image digest}"
: "${DB_HOST:?set DB_HOST to the private PostgreSQL endpoint}"

[[ "$service" == identity || "$service" == config ]] || { echo "unknown service" >&2; exit 1; }
[[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "digest must be sha256" >&2; exit 1; }

# Environment parametrization with DEV-preserving defaults.
env_name="${SUMAK_ENV:-dev}"
account="${SUMAK_ACCOUNT_ID:-632080579751}"
region="${SUMAK_REGION:-us-east-1}"
namespace="${SUMAK_NAMESPACE:-sumak-$env_name}"
profile="${SUMAK_PROFILE:-${AWS_PROFILE:-}}"
profile_args=()
[[ -n "$profile" ]] && profile_args=(--profile "$profile")

[[ "$(aws sts get-caller-identity "${profile_args[@]}" --query Account --output text)" == "$account" ]] || {
  echo "not the $env_name account" >&2; exit 1; }

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
release="$service-svc"
prefix="${service^^}"
image="$account.dkr.ecr.$region.amazonaws.com/sumak/$env_name/$release@$digest"
url="jdbc:postgresql://$DB_HOST:5432/sumak_$service?sslmode=require"

kubectl create namespace "$namespace" --dry-run=client -o yaml | kubectl apply -f -

secret_value() {
  aws secretsmanager get-secret-value "${profile_args[@]}" \
    --secret-id "rds-core-$env_name/$service-$1" \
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
  --from-literal="SUMAK_ENVIRONMENT=$env_name" --from-literal="AWS_REGION=$region")
if [[ "$service" == identity ]]; then
  # The service runs without DDL rights; the migration Job owns the schema.
  env_args+=(--from-literal=SPRING_FLYWAY_ENABLED=false)
  migration_user_key=SPRING_FLYWAY_USER
  migration_password_key=SPRING_FLYWAY_PASSWORD
  migration_env='[{name: SPRING_FLYWAY_ENABLED, value: "true"},
    {name: SPRING_FLYWAY_INIT_SQLS, value: "SET ROLE identity_owner"},
    {name: SPRING_MAIN_WEB_APPLICATION_TYPE, value: none},
    {name: IDENTITY_GRPC_ENABLED, value: "false"},
    {name: IDENTITY_OUTBOX_RELAY_ENABLED, value: "false"}]'
else
  migration_user_key=CONFIG_DB_MIGRATION_USERNAME
  migration_password_key=CONFIG_DB_MIGRATION_PASSWORD
  # A running relay would keep the one-off migration process alive.
  migration_env='[{name: SPRING_PROFILES_ACTIVE, value: migration},
    {name: CONFIG_OUTBOX_RELAY_ENABLED, value: "false"}]'
fi
# The optional platform (deploy_dev_platform.sh) provides the broker and the
# demo OIDC issuer. Without it the relay stays off and every token is rejected.
if kubectl get deployment kafka --namespace "$namespace" >/dev/null 2>&1; then
  env_args+=(--from-literal="${prefix}_OUTBOX_RELAY_ENABLED=true"
    --from-literal="${prefix}_KAFKA_BOOTSTRAP_SERVERS=kafka.$namespace.svc.cluster.local:9092")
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
  realm="$keycloak/realms/sumak-$env_name"
  env_args+=(--from-literal="IDENTITY_OIDC_ISSUER=$realm"
    --from-literal=IDENTITY_OIDC_AUDIENCE=identity-svc
    --from-literal="IDENTITY_OIDC_JWKS_URI=$realm/protocol/openid-connect/certs"
    --from-literal=IDENTITY_OIDC_ALLOW_HTTP_JWKS=true
    --from-literal="IDENTITY_OIDC_ADMIN_REALM_URL=$keycloak/admin/realms/sumak-$env_name"
    --from-literal="IDENTITY_OIDC_ADMIN_TOKEN_URI=$realm/protocol/openid-connect/token"
    --from-literal=IDENTITY_OIDC_ADMIN_CLIENT_ID=identity-svc-admin
    --from-literal=IDENTITY_OIDC_ADMIN_ALLOW_HTTP=true)
fi
notify=false
if [[ "$service" == config && -n "${NOTIFY_WEBHOOK_URL:-}" ]]; then
  [[ "$NOTIFY_WEBHOOK_URL" == https://* ]] || { echo "webhook URL must be HTTPS" >&2; exit 1; }
  notify_profile="${NOTIFY_AWS_PROFILE:-sumak-dev-integration}"
  notify_account="${NOTIFY_ACCOUNT_ID:-772355916718}"
  [[ "$(aws sts get-caller-identity --profile "$notify_profile" \
    --query Account --output text)" == "$notify_account" ]] || {
    echo "not the integration account" >&2; exit 1; }
  notify=true
  env_args+=(--from-literal=SUMAK_NOTIFY_WEBHOOK_ENABLED=true)
fi
kubectl create configmap "$release-env" --namespace "$namespace" "${env_args[@]}" \
  --dry-run=client -o yaml | kubectl apply -f -

if [[ "$oidc" == true ]]; then
  kubectl get secret keycloak-secrets --namespace "$namespace" -o json |
    jq '{stringData:{IDENTITY_OIDC_ADMIN_CLIENT_SECRET:(.data.IDENTITY_ADMIN_CLIENT_SECRET|@base64d)}}' |
    kubectl patch secret "$release-db" --namespace "$namespace" --patch-file /dev/stdin >/dev/null
fi

if [[ "$notify" == true ]]; then
  webhook_secret() {
    aws ssm get-parameter --profile "$notify_profile" --name "/sumak/$env_name/n8n/$1" \
      --with-decryption --query Parameter.Value --output text
  }
  jq -n --rawfile url <(printf '%s' "$NOTIFY_WEBHOOK_URL") \
    --rawfile credential <(webhook_secret webhook-credential) \
    --rawfile hmac <(webhook_secret webhook-hmac-key) \
    'def value: rtrimstr("\n") | if length == 0 then error("empty webhook setting") else @base64 end;
     {data:{SUMAK_NOTIFY_WEBHOOK_URL:($url|value),
       SUMAK_NOTIFY_WEBHOOK_CREDENTIAL:($credential|value),
       SUMAK_NOTIFY_WEBHOOK_HMAC_KEY:($hmac|value)}}' |
    kubectl patch secret "$release-db" --namespace "$namespace" --patch-file /dev/stdin >/dev/null
  echo "secret/$release-db webhook settings applied"
fi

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
  --values "$root/config/$env_name/$release-values.yaml" --set-string "image.digest=$digest" \
  --atomic --cleanup-on-fail --wait --timeout 10m --history-max 5
# Pods read the ConfigMap and Secret only at start.
kubectl rollout restart "deployment/$release" --namespace "$namespace"
kubectl rollout status "deployment/$release" --namespace "$namespace" --timeout=5m
