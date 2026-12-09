#!/usr/bin/env bash
# QA-only demo dependencies: single-node Kafka, RabbitMQ and Keycloak with a
# synthetic realm. Run deploy_qa_service.sh afterwards so the services pick them up.
# Requires AWS_PROFILE for QA, KUBECONFIG reaching the private API, jq, openssl.
# Every secret is generated inside the cluster, kept only there and never printed.
set -euo pipefail

usage="usage: deploy_qa_platform.sh <kafka sha256:...> <keycloak sha256:...> <rabbitmq sha256:...>"
kafka_digest="${1:?$usage}"
keycloak_digest="${2:?$usage}"
rabbitmq_digest="${3:?$usage}"
for digest in "$kafka_digest" "$keycloak_digest" "$rabbitmq_digest"; do
  [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "digest must be sha256" >&2; exit 1; }
done
[[ "$(aws sts get-caller-identity --query Account --output text)" == 183172833766 ]] || {
  echo "not the QA account" >&2; exit 1; }

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
namespace=sumak-qa
registry=183172833766.dkr.ecr.us-east-1.amazonaws.com/sumak/qa
kubectl create namespace "$namespace" --dry-run=client -o yaml | kubectl apply -f -

# Creates the Secret if needed and adds only the keys that are missing, so a
# later run never rotates a value that running pods already use. Arguments are
# KEY (random 48 hex characters) or KEY=literal (non-secret names).
ensure_secret() {
  local name="$1"; shift
  local existing='[]'
  if kubectl get secret "$name" --namespace "$namespace" >/dev/null 2>&1; then
    existing="$(kubectl get secret "$name" --namespace "$namespace" -o json | jq -c '.data // {} | keys')"
  else
    kubectl create secret generic "$name" --namespace "$namespace" >/dev/null
    echo "secret/$name created"
  fi
  local entry key value
  for entry in "$@"; do
    key="${entry%%=*}"
    jq -e --arg k "$key" 'index($k)' <<<"$existing" >/dev/null && continue
    if [[ "$entry" == *=* ]]; then value="${entry#*=}"; else value="$(openssl rand -hex 24)"; fi
    jq -n --arg k "$key" --arg v "$value" '{stringData:{($k):$v}}' |
      kubectl patch secret "$name" --namespace "$namespace" --patch-file /dev/stdin >/dev/null
    echo "secret/$name key $key added"
  done
}

ensure_secret keycloak-secrets IDENTITY_ADMIN_CLIENT_SECRET DEMO_USER_PASSWORD \
  NOTIFICATION_KEYCLOAK_CLIENT_SECRET NOTIFICATION_KEYCLOAK_USER_PASSWORD \
  KC_BOOTSTRAP_ADMIN_USERNAME=sumak-qa-admin KC_BOOTSTRAP_ADMIN_PASSWORD
ensure_secret rabbitmq-secrets RABBITMQ_DEFAULT_USER=sumak RABBITMQ_DEFAULT_PASS
ensure_secret grpc-service-tokens CITIZEN_GRPC_SERVICE_TOKEN NOTIFICATION_GRPC_SERVICE_TOKEN

kubectl create configmap keycloak-realm --namespace "$namespace" \
  --from-file="$root/infra/k8s/qa/sumak-qa-realm.json" --dry-run=client -o yaml |
  kubectl apply -f -

sed "s#KAFKA_IMAGE#$registry/kafka@$kafka_digest#" "$root/infra/k8s/qa/kafka.yaml" |
  kubectl apply -f -
sed "s#RABBITMQ_IMAGE#$registry/rabbitmq@$rabbitmq_digest#" "$root/infra/k8s/qa/rabbitmq.yaml" |
  kubectl apply -f -
sed "s#KEYCLOAK_IMAGE#$registry/keycloak@$keycloak_digest#" "$root/infra/k8s/qa/keycloak.yaml" |
  kubectl apply -f -
kubectl rollout status deployment/kafka --namespace "$namespace" --timeout=5m
kubectl rollout status deployment/rabbitmq --namespace "$namespace" --timeout=5m
kubectl rollout status deployment/keycloak --namespace "$namespace" --timeout=7m

# Topic names carry the environment prefix exactly as the services build them
# (see infra/local/compose.yaml kafka-topics-init); config-svc has no prefix.
# The broker also auto-creates topics, so a failure here only warns.
topics="qa.sumak.identity.restricted.v1 qa.sumak.citizen_profile.restricted.v1 \
qa.sumak.citizen-profile.dlq.v1 qa.sumak.notification.dlq.v1 \
qa.sumak.notification.restricted.v1 sumak.config.configuration-rule-published.v1"
kubectl delete job kafka-topics-init --namespace "$namespace" --ignore-not-found --wait >/dev/null
kubectl apply -f - <<YAML
apiVersion: batch/v1
kind: Job
metadata: {name: kafka-topics-init, namespace: $namespace}
spec:
  backoffLimit: 2
  activeDeadlineSeconds: 300
  template:
    spec:
      restartPolicy: Never
      automountServiceAccountToken: false
      securityContext: {runAsNonRoot: true, runAsUser: 1000, seccompProfile: {type: RuntimeDefault}}
      containers:
        - name: topics
          image: $registry/kafka@$kafka_digest
          command: [/bin/sh, -c]
          args:
            - |
              set -e
              for t in $topics; do
                /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka.$namespace.svc.cluster.local:9092 \
                  --create --if-not-exists --topic "\$t" --partitions 1 --replication-factor 1
              done
          securityContext:
            allowPrivilegeEscalation: false
            capabilities: {drop: [ALL]}
          resources:
            requests: {cpu: 50m, memory: 256Mi}
            limits: {cpu: 500m, memory: 512Mi}
YAML
kubectl wait --namespace "$namespace" --for=condition=complete job/kafka-topics-init --timeout=180s ||
  echo "WARN: kafka-topics-init did not complete; relying on broker auto-creation" >&2

# notification-svc reads login/logout events with a master-realm user: Keycloak 26
# answers 401 to service-account tokens on the admin events API. The user and its
# password come from keycloak-secrets; the script is idempotent.
kubectl delete job keycloak-events-init --namespace "$namespace" --ignore-not-found --wait >/dev/null
kubectl apply -f - <<YAML
apiVersion: batch/v1
kind: Job
metadata: {name: keycloak-events-init, namespace: $namespace}
spec:
  backoffLimit: 2
  activeDeadlineSeconds: 300
  template:
    spec:
      restartPolicy: Never
      automountServiceAccountToken: false
      securityContext: {runAsNonRoot: true, runAsUser: 10001, seccompProfile: {type: RuntimeDefault}}
      containers:
        - name: events-init
          image: $registry/keycloak@$keycloak_digest
          command: [/bin/bash, -c]
          args:
            - |
              set -e
              K=/opt/keycloak/bin/kcadm.sh
              export HOME=/tmp
              \$K config credentials --server http://keycloak.$namespace.svc.cluster.local:8080 --realm master \
                --user "\$KC_BOOTSTRAP_ADMIN_USERNAME" --password "\$KC_BOOTSTRAP_ADMIN_PASSWORD"
              \$K create users -r master -s username=notification-events -s enabled=true 2>/dev/null || true
              \$K set-password -r master --username notification-events --new-password "\$NOTIFICATION_KEYCLOAK_USER_PASSWORD"
              \$K add-roles -r master --uusername notification-events --cclientid sumak-qa-realm \
                --rolename view-events --rolename view-users
              echo "keycloak events user ready"
          envFrom: [{secretRef: {name: keycloak-secrets}}]
          securityContext:
            allowPrivilegeEscalation: false
            readOnlyRootFilesystem: true
            capabilities: {drop: [ALL]}
          volumeMounts: [{name: tmp, mountPath: /tmp}]
          resources:
            requests: {cpu: 100m, memory: 256Mi}
            limits: {cpu: "1", memory: 512Mi}
      volumes: [{name: tmp, emptyDir: {sizeLimit: 64Mi}}]
YAML
kubectl wait --namespace "$namespace" --for=condition=complete job/keycloak-events-init --timeout=240s || {
  kubectl logs --namespace "$namespace" job/keycloak-events-init --tail=40 >&2; exit 1; }
