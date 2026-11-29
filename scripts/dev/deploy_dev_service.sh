#!/usr/bin/env bash
# Migrates and deploys identity-svc or config-svc to the private DEV cluster.
# Requires: AWS_PROFILE for DEV, KUBECONFIG reaching the private API (SSM port
# forwarding), jq, kubectl, helm, terraform output of the postgresql root in
# DB_HOST, and the ECR image digest. Secret values are never printed.
set -euo pipefail

service="${1:?usage: deploy_dev_service.sh identity|config sha256:<digest>}"
digest="${2:?missing image digest}"
: "${DB_HOST:?set DB_HOST to the private PostgreSQL endpoint}"

[[ "$service" == identity || "$service" == config ]] || { echo "unknown service" >&2; exit 1; }
[[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "digest must be sha256" >&2; exit 1; }
[[ "$(aws sts get-caller-identity --query Account --output text)" == 632080579751 ]] || {
  echo "not the DEV account" >&2; exit 1; }

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
namespace=sumak-dev
release="$service-svc"
prefix="${service^^}"
image="632080579751.dkr.ecr.us-east-1.amazonaws.com/sumak/dev/$release@$digest"
url="jdbc:postgresql://$DB_HOST:5432/sumak_$service?sslmode=require"

kubectl create namespace "$namespace" --dry-run=client -o yaml | kubectl apply -f -

secret_value() {
  aws secretsmanager get-secret-value --secret-id "rds-core-dev/$service-$1" \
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
  --from-literal=SUMAK_ENVIRONMENT=dev --from-literal=AWS_REGION=us-east-1)
if [[ "$service" == identity ]]; then
  # The service runs without DDL rights; the migration Job owns the schema.
  env_args+=(--from-literal=SPRING_FLYWAY_ENABLED=false)
  migration_user_key=SPRING_FLYWAY_USER
  migration_password_key=SPRING_FLYWAY_PASSWORD
  migration_env='[{name: SPRING_FLYWAY_ENABLED, value: "true"},
    {name: SPRING_FLYWAY_INIT_SQLS, value: "SET ROLE identity_owner"},
    {name: SPRING_MAIN_WEB_APPLICATION_TYPE, value: none},
    {name: IDENTITY_GRPC_ENABLED, value: "false"}]'
else
  migration_user_key=CONFIG_DB_MIGRATION_USERNAME
  migration_password_key=CONFIG_DB_MIGRATION_PASSWORD
  migration_env='[{name: SPRING_PROFILES_ACTIVE, value: migration}]'
fi
kubectl create configmap "$release-env" --namespace "$namespace" "${env_args[@]}" \
  --dry-run=client -o yaml | kubectl apply -f -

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
  --values "$root/config/dev/$release-values.yaml" --set-string "image.digest=$digest" \
  --atomic --cleanup-on-fail --wait --timeout 10m --history-max 5
