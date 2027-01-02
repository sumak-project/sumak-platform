#!/usr/bin/env bash
# Usage: scripts/qa/switch_host.sh <new-host> [old-host]
# Re-points the QA manual fixes (see memory sumak-qa-estado) to a new public host (e.g. the DNS name
# assigned for the demo). Prereqs: lab on, a tunnel to the cluster and DB (PGPORT, default 25432),
# DNS of <new-host> already pointing (CNAME) to the ALB, so the Let's Encrypt step can be used.
# Idempotent. Old host stays in Keycloak redirects, so both keep logging in.
set -euo pipefail
new=${1:?usage: switch-qa-host.sh <new-host> [old-host]}
old=${2:-sumak-qa-1032317220.us-east-1.elb.amazonaws.com}
: "${AWS_PROFILE:=sumak-qa}"; export AWS_PROFILE AWS_REGION=${AWS_REGION:-us-east-1}  # credentials: your usual AWS_* / *_FILE variables
K="${KUBECTL:-kubectl} -n sumak-qa"   # set KUBECTL to pass --server/--tls-server-name when using the tunnel

echo "== 1. certificate for $new"
if [[ ${SKIP_CERT:-0} == 1 ]]; then
  echo "skipping certificate (already installed)"
elif getent hosts "$new" >/dev/null && [[ -x ${CERTBOT:-certbot} ]] && [[ ${SELF_SIGNED:-0} != 1 ]]; then
  echo "DNS resolves: use the repo's ACME script (needs the repo checked out):"
  echo "  CERTBOT=\${CERTBOT:-certbot} scripts/security/entry_certificate_acme.sh qa $new"
  echo "  (or rerun this script with SELF_SIGNED=1 to continue with a self-signed cert)"
  exit 0
else
  d=$(mktemp -d); trap 'rm -rf "$d"' EXIT
  openssl req -x509 -newkey rsa:2048 -nodes -days 90 -keyout "$d/k.pem" -out "$d/c.pem" \
    -subj "/CN=$new" -addext "subjectAltName=DNS:$new" 2>/dev/null
  arn=$(aws acm import-certificate --certificate fileb://"$d/c.pem" --private-key fileb://"$d/k.pem" --query CertificateArn --output text)
  lb=$(aws elbv2 describe-load-balancers --names sumak-qa --query 'LoadBalancers[0].LoadBalancerArn' --output text)
  l=$(aws elbv2 describe-listeners --load-balancer-arn "$lb" --query 'Listeners[?Port==`443`].ListenerArn' --output text)
  aws elbv2 modify-listener --listener-arn "$l" --certificates CertificateArn="$arn" >/dev/null
  echo "listener 443 -> $arn"
fi

echo "== 2. Keycloak: client redirects + frontendUrl"
$K exec deploy/keycloak -- sh -c '
export HOME=/tmp; C=/opt/keycloak/bin/kcadm.sh
$C config credentials --server http://localhost:8080 --realm master --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null
id=$($C get clients -r sumak-qa -q clientId=sumak-qa-web --fields id --format csv --noquotes)
$C update clients/$id -r sumak-qa -s "redirectUris+=https://'"$new"'/*" -s "webOrigins+=https://'"$new"'" >/dev/null
$C update realms/sumak-qa -s "attributes.frontendUrl=https://'"$new"'" >/dev/null
echo keycloak ok'

echo "== 3. issuer in configmaps + rollout"
for c in api-gateway-env:GATEWAY_OIDC_ISSUER bff-admin-env:BFF_ADMIN_OIDC_ISSUER identity-svc-env:IDENTITY_OIDC_ISSUER; do
  cm=${c%%:*}; key=${c##*:}
  $K patch cm "$cm" --type merge -p "{\"data\":{\"$key\":\"https://$new/realms/sumak-qa\"}}" >/dev/null
done

echo "== 4. identity_account.issuer"
pw=$(aws secretsmanager get-secret-value --secret-id rds-core-qa/identity-migration --query SecretString --output text)
PGPASSWORD=$pw PGSSLMODE=require psql -h 127.0.0.1 -p "${PGPORT:-25432}" -U identity_migration -d sumak_identity -v ON_ERROR_STOP=1 -c \
  "BEGIN; SET LOCAL ROLE identity_owner; UPDATE identity_account SET issuer='https://$new/realms/sumak-qa' WHERE issuer='https://$old/realms/sumak-qa'; COMMIT;"

$K rollout restart deploy/api-gateway deploy/bff-admin deploy/identity-svc >/dev/null
$K rollout status deploy/api-gateway --timeout=240s
echo "== 5. APK (runs in GitHub Actions)"
echo "gh workflow run qa-apk.yml --repo sumak-project/sumak-platform --ref dev -f web_origin=https://$new -f preview=false"
echo "done: open https://$new"
