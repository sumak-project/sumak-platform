#!/usr/bin/env bash
# Optional single-node Kafka and Keycloak with a synthetic realm. Run the
# service deploy script afterwards so the services pick them up.
# Requires AWS profile for the target account, KUBECONFIG reaching the private
# API, jq, openssl. Demo components: plain HTTP and PLAINTEXT inside the
# cluster, no authentication on Kafka, no persistence or replication; Keycloak
# uses an embedded database; a restart re-imports the realm. Its secret is
# generated in the cluster and never printed.
#
# Environment parametrization (defaults preserve DEV behavior):
#   SUMAK_ENV         environment name (default: dev; QA uses qa)
#   SUMAK_ACCOUNT_ID  required account ID (default DEV 632080579751)
#   SUMAK_REGION      AWS region (default us-east-1)
#   SUMAK_NAMESPACE   Kubernetes namespace (default sumak-$SUMAK_ENV)
#   SUMAK_PROFILE     AWS profile (default: AWS_PROFILE)
set -euo pipefail

kafka_digest="${1:?usage: deploy_dev_platform.sh <kafka sha256:...> <keycloak sha256:...>}"
keycloak_digest="${2:?missing keycloak digest}"
for digest in "$kafka_digest" "$keycloak_digest"; do
  [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "digest must be sha256" >&2; exit 1; }
done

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
registry="$account.dkr.ecr.$region.amazonaws.com/sumak/$env_name"
k8s="$root/infra/k8s/$env_name"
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
  --from-file="$k8s/sumak-$env_name-realm.json" --dry-run=client -o yaml |
  kubectl apply -f -

sed "s#KAFKA_IMAGE#$registry/kafka@$kafka_digest#" "$k8s/kafka.yaml" |
  kubectl apply -f -
sed "s#KEYCLOAK_IMAGE#$registry/keycloak@$keycloak_digest#" "$k8s/keycloak.yaml" |
  kubectl apply -f -
kubectl rollout status deployment/kafka --namespace "$namespace" --timeout=5m
kubectl rollout status deployment/keycloak --namespace "$namespace" --timeout=7m
