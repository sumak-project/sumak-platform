#!/usr/bin/env bash
# Publicly trusted certificate (Let's Encrypt, HTTP-01) for the entry load
# balancer, validated through its port 80 listener: no DNS record is needed
# beyond the CNAME. Requires public_ingress = true. Re-run to renew (90 days).
#
#   entry_certificate_acme.sh <env> <hostname>
#
# First switch from the provisional self-signed certificate: ACM rejects the
# re-import (missing Key Usages). Move ~/.sumak/tls/<env>/certificate-arn aside,
# run `entry_certificate.sh import <env> <issue dir>/certificate.pem
# <issue dir>/chain.pem`, set certificate_arn in operator.auto.tfvars and apply.
# Later renewals re-import into the same ARN.
#
# CERTBOT selects the certbot binary; ACME_STAGING=1 issues an untrusted test
# certificate and does not import it.
set -euo pipefail
umask 077

self="$(readlink -f "${BASH_SOURCE[0]}")"

if [[ "${1:-}" == hook ]]; then
  aws_() { aws --profile "$ACME_PROFILE" --region us-east-1 "$@"; }
  state="$ACME_DIR/rule-$CERTBOT_TOKEN"
  if [[ "$2" == auth ]]; then
    aws_ elbv2 create-rule --listener-arn "$ACME_LISTENER" --priority 1 \
      --conditions "Field=path-pattern,Values=/.well-known/acme-challenge/$CERTBOT_TOKEN" \
      --actions "Type=fixed-response,FixedResponseConfig={StatusCode=200,ContentType=text/plain,MessageBody=$CERTBOT_VALIDATION}" \
      --query 'Rules[0].RuleArn' --output text >"$state"
    url="http://$CERTBOT_DOMAIN/.well-known/acme-challenge/$CERTBOT_TOKEN"
    for _ in $(seq 1 30); do
      [[ "$(curl -s -m 5 "$url" || true)" == "$CERTBOT_VALIDATION" ]] && exit 0
      sleep 4
    done
    echo "challenge not served at $url" >&2
    exit 1
  fi
  [[ ! -s "$state" ]] || { aws_ elbv2 delete-rule --rule-arn "$(<"$state")"; rm -f "$state"; }
  exit 0
fi

env="${1:-}"; host="${2:-}"
case "$env" in
  dev) profile=sumak-dev; account=183172833766 ;;
  qa) profile=sumak-qa; account=183172833766 ;;
  prod) profile=sumak-prod-core; account=369879349549 ;;
  *) echo "usage: $0 <dev|qa|prod> <hostname>" >&2; exit 1 ;;
esac
certificate="$(dirname "$self")/entry_certificate.sh"
certbot="${CERTBOT:-certbot}"
command -v "$certbot" >/dev/null || { echo "certbot not found; set CERTBOT" >&2; exit 1; }
aws_() { aws --profile "$profile" --region us-east-1 "$@"; }
[[ "$(aws_ sts get-caller-identity --query Account --output text)" == "$account" ]] || {
  echo "not the $env account" >&2; exit 1; }
alb="$(aws_ elbv2 describe-load-balancers --names "sumak-$env" \
  --query 'LoadBalancers[0].LoadBalancerArn' --output text)"
listener="$(aws_ elbv2 describe-listeners --load-balancer-arn "$alb" \
  --query 'Listeners[?Port==`80`].ListenerArn | [0]' --output text)"
[[ "$listener" == arn:* ]] || { echo "no port 80 listener; enable public_ingress" >&2; exit 1; }

# Reuses the key in ~/.sumak/tls/<env>/ and writes a CSR for this hostname.
"$certificate" csr "$env" "$host" >/dev/null
dir="$HOME/.sumak/tls/$env"
acme="$dir/acme"
out="$(mktemp -d "$dir/issue.XXXXXX")"
mkdir -p "$acme"
export ACME_PROFILE="$profile" ACME_LISTENER="$listener" ACME_DIR="$acme"
staging=()
[[ "${ACME_STAGING:-0}" != 1 ]] || staging=(--staging)

"$certbot" certonly --non-interactive --agree-tos --register-unsafely-without-email \
  "${staging[@]}" --manual --preferred-challenges http \
  --manual-auth-hook "$self hook auth" --manual-cleanup-hook "$self hook cleanup" \
  --config-dir "$acme/config" --work-dir "$acme/work" --logs-dir "$acme/logs" \
  --csr "$dir/entry.csr" --cert-path "$out/certificate.pem" \
  --chain-path "$out/chain.pem" --fullchain-path "$out/fullchain.pem" -d "$host"

if [[ "${ACME_STAGING:-0}" == 1 ]]; then
  echo "staging certificate in $out (not imported)"
else
  "$certificate" import "$env" "$out/certificate.pem" "$out/chain.pem"
fi
