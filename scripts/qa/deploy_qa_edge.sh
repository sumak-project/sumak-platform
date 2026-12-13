#!/usr/bin/env bash
# Deploys bff-admin or api-gateway to the private QA cluster. Deploy bff-admin
# first, after identity-svc, config-svc and deploy_qa_platform.sh.
# api-gateway only: NOTIFY_WEBHOOK_URL enables the login notification. Its two
# secrets are read from the non-production n8n account (NOTIFY_AWS_PROFILE) and
# kept in the Secret api-gateway-notify, which later runs keep using.
# Requires: AWS_PROFILE for QA, KUBECONFIG reaching the private API (SSM port
# forwarding), jq, kubectl, helm, openssl and the ECR image digest.
set -euo pipefail

component="${1:?usage: deploy_qa_edge.sh bff-admin|api-gateway sha256:<digest>}"
digest="${2:?missing image digest}"

[[ "$component" == bff-admin || "$component" == api-gateway ]] || { echo "unknown component" >&2; exit 1; }
[[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "digest must be sha256" >&2; exit 1; }
[[ "$(aws sts get-caller-identity --query Account --output text)" == 183172833766 ]] || {
  echo "not the QA account" >&2; exit 1; }
aws ecr describe-images --region us-east-1 --repository-name "sumak/qa/$component" \
  --image-ids "imageDigest=$digest" --query 'imageDetails[0].imageDigest' --output text >/dev/null

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
python3 "$root/scripts/qa/browser_edge.py" --check-origin
namespace=sumak-qa
domain="$namespace.svc.cluster.local"
kubectl get deployment keycloak --namespace "$namespace" >/dev/null

# Only issuer validation uses the browser origin; JWKS stays inside the cluster.
keycloak="http://keycloak.$domain:8080"
realm="$SUMAK_QA_WEB_ORIGIN/realms/sumak-qa"
jwks="$keycloak/realms/sumak-qa/protocol/openid-connect/certs"

notify_args=()
if [[ "$component" == bff-admin ]]; then
  kubectl apply -f "$root/infra/k8s/qa/grpc-headless.yaml"
  env_args=(--from-literal="BFF_ADMIN_OIDC_ISSUER=$realm"
    --from-literal=BFF_ADMIN_OIDC_AUDIENCE=identity-svc
    --from-literal="BFF_ADMIN_OIDC_JWKS_URI=$jwks"
    --from-literal=BFF_ADMIN_OIDC_ALLOW_HTTP_JWKS=true
    --from-literal="BFF_ADMIN_IDENTITY_GRPC_TARGET=dns:///identity-svc-headless.$domain:9090"
    --from-literal="BFF_ADMIN_CONFIG_GRPC_TARGET=dns:///config-svc-headless.$domain:9090"
    --from-literal="BFF_ADMIN_NOTIFICATION_GRPC_TARGET=dns:///notification-svc-headless.$domain:9090"
    --from-literal=SUMAK_ENV=qa --from-literal=SUMAK_ENVIRONMENT=qa --from-literal=AWS_REGION=us-east-1)
  # The notification gRPC token is copied from the in-cluster Secret created by
  # deploy_qa_platform.sh; it never leaves the cluster nor reaches a command line.
  if kubectl get secret grpc-service-tokens --namespace "$namespace" >/dev/null 2>&1; then
    kubectl get secret grpc-service-tokens --namespace "$namespace" -o json |
      jq --arg ns "$namespace" '{apiVersion:"v1",kind:"Secret",
        metadata:{name:"bff-admin-secrets",namespace:$ns},type:"Opaque",
        data:{BFF_ADMIN_NOTIFICATION_GRPC_SERVICE_TOKEN:.data.NOTIFICATION_GRPC_SERVICE_TOKEN}}' |
      kubectl apply --server-side --force-conflicts -f - >/dev/null
    notify_args=(--set-string config.existingSecret=bff-admin-secrets)
  fi
else
  env_args=(--from-literal="GATEWAY_BFF_ADMIN_URI=http://bff-admin.$domain:8080"
    --from-literal="GATEWAY_KEYCLOAK_URI=$keycloak"
    --from-literal=GATEWAY_KEYCLOAK_REALM=sumak-qa
    --from-literal="GATEWAY_OIDC_ISSUER=$realm"
    --from-literal=GATEWAY_OIDC_AUDIENCE=identity-svc
    --from-literal="GATEWAY_OIDC_JWKS_URI=$jwks"
    --from-literal=GATEWAY_OIDC_ALLOW_HTTP_JWKS=true
    --from-literal=SUMAK_ENV=qa --from-literal=SUMAK_ENVIRONMENT=qa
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
if [[ "$component" == api-gateway && -n "${NOTIFY_WEBHOOK_URL:-}" ]]; then
  [[ "$NOTIFY_WEBHOOK_URL" == https://* ]] || { echo "webhook URL must be HTTPS" >&2; exit 1; }
  notify_profile="${NOTIFY_AWS_PROFILE:-sumak-dev-integration}"
  [[ "$(aws sts get-caller-identity --profile "$notify_profile" \
    --query Account --output text)" == 772355916718 ]] || {
    echo "not the non-production n8n account" >&2; exit 1; }
  webhook_secret() {
    aws ssm get-parameter --profile "$notify_profile" --region us-east-1 \
      --name "/sumak/qa/n8n/$1" --with-decryption --query Parameter.Value --output text
  }
  # Values pass through file descriptors, never through process arguments.
  jq -n --arg namespace "$namespace" --rawfile url <(printf '%s' "$NOTIFY_WEBHOOK_URL") \
    --rawfile credential <(webhook_secret webhook-credential) \
    --rawfile hmac <(webhook_secret webhook-hmac-key) \
    'def value: rtrimstr("\n") | if length == 0 then error("empty webhook setting") else @base64 end;
     {apiVersion:"v1",kind:"Secret",metadata:{name:"api-gateway-notify",namespace:$namespace},
       data:{SUMAK_NOTIFY_WEBHOOK_URL:($url|value),
         SUMAK_NOTIFY_WEBHOOK_CREDENTIAL:($credential|value),
         SUMAK_NOTIFY_WEBHOOK_HMAC_KEY:($hmac|value)}}' |
    kubectl apply --server-side --force-conflicts -f - >/dev/null
  echo "secret/api-gateway-notify applied"
fi
if [[ "$component" == api-gateway ]] &&
  kubectl get secret api-gateway-notify --namespace "$namespace" >/dev/null 2>&1; then
  notify_args=(--set-string config.existingSecret=api-gateway-notify)
fi
env_args+=(--from-literal="OTEL_SERVICE_NAME=$component"
  --from-literal=OTEL_TRACES_SAMPLER=parentbased_traceidratio --from-literal=OTEL_TRACES_SAMPLER_ARG=1.0
  --from-literal=OTEL_EXPORTER_OTLP_ENDPOINT=http://otel-collector:4317 --from-literal=OTEL_EXPORTER_OTLP_PROTOCOL=grpc)
kubectl create configmap "$component-env" --namespace "$namespace" "${env_args[@]}" \
  --dry-run=client -o yaml | kubectl apply -f -

helm upgrade "$component" "$root/infra/helm/service" --install --namespace "$namespace" \
  --values "$root/config/qa/$component-values.yaml" --set-string "image.digest=$digest" "${notify_args[@]}" \
  --atomic --cleanup-on-fail --wait --timeout 10m --history-max 5
# Pods read the ConfigMap and certificate only at start.
kubectl rollout restart "deployment/$component" --namespace "$namespace"
kubectl rollout status "deployment/$component" --namespace "$namespace" --timeout=5m
