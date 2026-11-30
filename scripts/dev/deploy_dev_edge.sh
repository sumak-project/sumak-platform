#!/usr/bin/env bash
# Deploys bff-admin or api-gateway to the private DEV cluster. Deploy bff-admin
# first, after identity-svc, config-svc and deploy_dev_platform.sh.
# Requires: AWS_PROFILE for DEV, KUBECONFIG reaching the private API (SSM port
# forwarding), jq, kubectl, helm, openssl and the ECR image digest.
set -euo pipefail

component="${1:?usage: deploy_dev_edge.sh bff-admin|api-gateway sha256:<digest>}"
digest="${2:?missing image digest}"

[[ "$component" == bff-admin || "$component" == api-gateway ]] || { echo "unknown component" >&2; exit 1; }
[[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "digest must be sha256" >&2; exit 1; }
[[ "$(aws sts get-caller-identity --query Account --output text)" == 632080579751 ]] || {
  echo "not the DEV account" >&2; exit 1; }
aws ecr describe-images --region us-east-1 --repository-name "sumak/dev/$component" \
  --image-ids "imageDigest=$digest" --query 'imageDetails[0].imageDigest' --output text >/dev/null

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
namespace=sumak-dev
domain="$namespace.svc.cluster.local"
kubectl get deployment keycloak --namespace "$namespace" >/dev/null

# The issuer is the fixed Keycloak host name. Plain HTTP stays inside the cluster.
keycloak="http://keycloak.$domain:8080"
realm="$keycloak/realms/sumak-dev"
jwks="$realm/protocol/openid-connect/certs"

if [[ "$component" == bff-admin ]]; then
  kubectl apply -f "$root/infra/k8s/dev/grpc-headless.yaml"
  env_args=(--from-literal="BFF_ADMIN_OIDC_ISSUER=$realm"
    --from-literal=BFF_ADMIN_OIDC_AUDIENCE=identity-svc
    --from-literal="BFF_ADMIN_OIDC_JWKS_URI=$jwks"
    --from-literal=BFF_ADMIN_OIDC_ALLOW_HTTP_JWKS=true
    --from-literal="BFF_ADMIN_IDENTITY_GRPC_TARGET=dns:///identity-svc-headless.$domain:9090"
    --from-literal="BFF_ADMIN_CONFIG_GRPC_TARGET=dns:///config-svc-headless.$domain:9090"
    --from-literal=SUMAK_ENVIRONMENT=dev --from-literal=AWS_REGION=us-east-1)
else
  env_args=(--from-literal="GATEWAY_BFF_ADMIN_URI=http://bff-admin.$domain:8080"
    --from-literal="GATEWAY_KEYCLOAK_URI=$keycloak"
    --from-literal=GATEWAY_KEYCLOAK_REALM=sumak-dev
    --from-literal="GATEWAY_OIDC_ISSUER=$realm"
    --from-literal=GATEWAY_OIDC_AUDIENCE=identity-svc
    --from-literal="GATEWAY_OIDC_JWKS_URI=$jwks"
    --from-literal=GATEWAY_OIDC_ALLOW_HTTP_JWKS=true
    --from-literal=SERVER_SSL_CERTIFICATE=file:/etc/tls/tls.crt
    --from-literal=SERVER_SSL_CERTIFICATE_PRIVATE_KEY=file:/etc/tls/tls.key)
  # Self-signed certificate for the load balancer hop, generated once per
  # environment. Delete the Secret and run again to renew it.
  if ! kubectl get secret api-gateway-tls --namespace "$namespace" >/dev/null 2>&1; then
    tls="$(mktemp -d "${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}/gateway-tls.XXXXXX")"
    trap 'rm -rf "$tls"' EXIT
    openssl req -x509 -newkey rsa:2048 -sha256 -nodes -days 365 -quiet \
      -subj "/CN=api-gateway.$domain" \
      -addext "subjectAltName=DNS:api-gateway.$domain,DNS:localhost" \
      -keyout "$tls/tls.key" -out "$tls/tls.crt"
    kubectl create secret tls api-gateway-tls --namespace "$namespace" \
      --cert="$tls/tls.crt" --key="$tls/tls.key" >/dev/null
    echo "secret/api-gateway-tls created"
  fi
fi
kubectl create configmap "$component-env" --namespace "$namespace" "${env_args[@]}" \
  --dry-run=client -o yaml | kubectl apply -f -

helm upgrade "$component" "$root/infra/helm/service" --install --namespace "$namespace" \
  --values "$root/config/dev/$component-values.yaml" --set-string "image.digest=$digest" \
  --atomic --cleanup-on-fail --wait --timeout 10m --history-max 5
# Pods read the ConfigMap and certificate only at start.
kubectl rollout restart "deployment/$component" --namespace "$namespace"
kubectl rollout status "deployment/$component" --namespace "$namespace" --timeout=5m
