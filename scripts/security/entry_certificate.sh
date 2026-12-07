#!/usr/bin/env bash
# Certificate of the public entry load balancer, kept outside Terraform state.
# The private key never leaves ~/.sumak/tls/<env>/.
#
#   entry_certificate.sh csr <env> <hostname>
#     Creates entry.key (once), entry.csr and a provisional selfsigned.crt.
#   entry_certificate.sh import <env> [certificate.pem [chain.pem]]
#     Imports into ACM, or re-imports into the ARN stored in certificate-arn.
#     Without a certificate it uses selfsigned.crt. Later pass the Cloudflare
#     Origin CA certificate signed from entry.csr and the Origin CA root.
set -euo pipefail
umask 077

usage() { echo "usage: $0 csr <env> <hostname> | import <env> [certificate [chain]]" >&2; exit 1; }
action="${1:-}"; env="${2:-}"
case "$env" in
  dev) profile=sumak-dev; account=183172833766 ;;
  qa) profile=sumak-qa; account=183172833766 ;;
  prod) profile=sumak-prod-core; account=369879349549 ;;
  *) usage ;;
esac
dir="$HOME/.sumak/tls/$env"
key="$dir/entry.key"

case "$action" in
  csr)
    host="${3:-}"
    [[ "$host" =~ ^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$ ]] || usage
    mkdir -p "$dir"
    chmod 700 "$dir"
    # An existing key is kept: certificates already signed for it stay usable.
    [[ -f "$key" ]] || openssl genpkey -quiet -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$key"
    openssl req -new -sha256 -key "$key" -subj "/CN=$host" \
      -addext "subjectAltName=DNS:$host" -out "$dir/entry.csr"
    openssl req -x509 -sha256 -days 90 -key "$key" -subj "/CN=$host" \
      -addext "subjectAltName=DNS:$host" -addext "extendedKeyUsage=serverAuth" \
      -out "$dir/selfsigned.crt"
    chmod 600 "$key" "$dir/entry.csr" "$dir/selfsigned.crt"
    echo "$dir/entry.csr"
    ;;
  import)
    certificate="${3:-$dir/selfsigned.crt}"; chain="${4:-}"
    [[ -f "$key" && -f "$certificate" ]] || { echo "run csr first" >&2; exit 1; }
    [[ "$(openssl x509 -in "$certificate" -noout -pubkey)" == "$(openssl pkey -in "$key" -pubout)" ]] || {
      echo "certificate does not match $key" >&2; exit 1; }
    [[ "$(aws sts get-caller-identity --profile "$profile" --query Account --output text)" == "$account" ]] || {
      echo "not the $env account" >&2; exit 1; }
    args=(--profile "$profile" --region us-east-1 --certificate "fileb://$certificate"
      --private-key "fileb://$key")
    [[ -z "$chain" ]] || args+=(--certificate-chain "fileb://$chain")
    if [[ -s "$dir/certificate-arn" ]]; then
      # Re-import keeps the ARN, so the listener picks it up without Terraform.
      args+=(--certificate-arn "$(<"$dir/certificate-arn")")
    else
      args+=(--tags Key=Project,Value=SUMAK "Key=Environment,Value=$env" "Key=Name,Value=sumak-$env-entry")
    fi
    arn="$(aws acm import-certificate "${args[@]}" --query CertificateArn --output text)"
    echo "$arn" >"$dir/certificate-arn"
    echo "$arn"
    ;;
  *) usage ;;
esac
