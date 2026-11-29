#!/usr/bin/env bash
# Runs live, synthetic OIDC acceptance and signature-rejection checks. No tokens are logged.
set -euo pipefail
: "${DEMO_PASSWORD_FILE:?set DEMO_PASSWORD_FILE to a protected synthetic-password file}"
: "${KEYCLOAK_URL:?set KEYCLOAK_URL}"
: "${IDENTITY_GRPC_TARGET:?set IDENTITY_GRPC_TARGET}"
: "${PROTO_ROOT:?set PROTO_ROOT}"
grpcurl_image="${GRPCURL_IMAGE:-fullstorydev/grpcurl:latest}"

password="$(<"$DEMO_PASSWORD_FILE")"
token="$(curl --fail --silent --show-error -X POST \
  "$KEYCLOAK_URL/realms/sumak-dev/protocol/openid-connect/token" \
  --data-urlencode grant_type=password --data-urlencode client_id=sumak-dev-cli \
  --data-urlencode username=demo-superadmin --data-urlencode "password=$password" |
  jq -er '.access_token')"
invoke() {
  docker run --rm --network host -v "$PROTO_ROOT:/protos:ro" "$grpcurl_image" \
    -plaintext -import-path /protos -proto identity/v1/identity_service.proto \
    -H "authorization: Bearer $1" -d "$2" "$IDENTITY_GRPC_TARGET" \
    sumak.auth.v1.IdentityService/MyAdminIdentity
}
invoke "$token" '{"context":{"requestId":"live-oidc-positive"}}' >/dev/null
bad_token="$(python3 - "$token" <<'PY'
import sys
parts = sys.argv[1].split(".")
index = len(parts[2]) // 2
parts[2] = parts[2][:index] + ("A" if parts[2][index] != "A" else "B") + parts[2][index + 1:]
print(".".join(parts))
PY
)"
result="$(mktemp)"
trap 'rm -f "$result"' EXIT
if invoke "$bad_token" '{"context":{"requestId":"live-oidc-negative"}}' >"$result" 2>&1; then
  printf 'FAIL: altered issuer token unexpectedly succeeded.\n' >&2
  exit 1
fi
if grep -Eq 'Unauthenticated|UNAUTHENTICATED' "$result"; then
  printf 'PASS: demo issuer token accepted and altered signature rejected.\n'
else
  printf 'FAIL: altered issuer token was not rejected as unauthenticated.\n' >&2
  exit 1
fi
