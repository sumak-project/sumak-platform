#!/usr/bin/env bash
# DEV-only demo dependencies: single-node Kafka and Keycloak with a synthetic
# realm. Run deploy_dev_service.sh afterwards so the services pick them up.
# Requires AWS_PROFILE for DEV, KUBECONFIG reaching the private API, jq, openssl.
set -euo pipefail

kafka_digest="${1:?usage: deploy_dev_platform.sh <kafka sha256:...> <keycloak sha256:...>}"
keycloak_digest="${2:?missing keycloak digest}"
for digest in "$kafka_digest" "$keycloak_digest"; do
  [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "digest must be sha256" >&2; exit 1; }
done
[[ "$(aws sts get-caller-identity --query Account --output text)" == 632080579751 ]] || {
  echo "not the DEV account" >&2; exit 1; }

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
namespace=sumak-dev
registry=632080579751.dkr.ecr.us-east-1.amazonaws.com/sumak/dev
kubectl create namespace "$namespace" --dry-run=client -o yaml | kubectl apply -f -

# Generated once and kept only in the cluster; never printed.
if ! kubectl get secret keycloak-secrets --namespace "$namespace" >/dev/null 2>&1; then
  for key in IDENTITY_ADMIN_CLIENT_SECRET DEMO_USER_PASSWORD; do
    printf '%s %s\n' "$key" "$(openssl rand -hex 24)"
  done | jq -Rn --arg ns "$namespace" \
    '{apiVersion:"v1",kind:"Secret",metadata:{name:"keycloak-secrets",namespace:$ns},
      type:"Opaque",stringData:([inputs|split(" ")|{(.[0]):.[1]}]|add)}' |
    kubectl create -f - >/dev/null
  echo "secret/keycloak-secrets created"
fi
kubectl create configmap keycloak-realm --namespace "$namespace" \
  --from-file="$root/infra/k8s/dev/sumak-dev-realm.json" --dry-run=client -o yaml |
  kubectl apply -f -

sed "s#KAFKA_IMAGE#$registry/kafka@$kafka_digest#" "$root/infra/k8s/dev/kafka.yaml" |
  kubectl apply -f -
sed "s#KEYCLOAK_IMAGE#$registry/keycloak@$keycloak_digest#" "$root/infra/k8s/dev/keycloak.yaml" |
  kubectl apply -f -
kubectl rollout status deployment/kafka --namespace "$namespace" --timeout=5m
kubectl rollout status deployment/keycloak --namespace "$namespace" --timeout=7m
