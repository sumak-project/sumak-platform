#!/usr/bin/env bash
# Runs deployed synthetic ABAC positive and denial checks. No tokens are logged.
set -euo pipefail
: "${DEMO_PASSWORD_FILE:?set DEMO_PASSWORD_FILE to a protected synthetic-password file}"
: "${KEYCLOAK_URL:?set KEYCLOAK_URL}"
: "${CONFIG_GRPC_TARGET:?set CONFIG_GRPC_TARGET}"
: "${PROTO_ROOT:?set PROTO_ROOT}"
grpcurl_image="${GRPCURL_IMAGE:-fullstorydev/grpcurl:latest}"

password="$(<"$DEMO_PASSWORD_FILE")"
token="$(curl --fail --silent --show-error -X POST \
  "$KEYCLOAK_URL/realms/sumak-dev/protocol/openid-connect/token" \
  --data-urlencode grant_type=password --data-urlencode client_id=sumak-dev-cli \
  --data-urlencode username=demo-works-admin --data-urlencode "password=$password" |
  jq -er '.access_token')"
invoke() {
  docker run --rm --network host -v "$PROTO_ROOT:/protos:ro" "$grpcurl_image" \
    -plaintext -import-path /protos -proto config/v1/config_service.proto \
    -H "authorization: Bearer $token" -d "$1" "$CONFIG_GRPC_TARGET" "$2"
}
invoke '{"context":{"requestId":"deployed-abac-positive"}}' \
  sumak.config.v1.ConfigService/AgeThresholds >/dev/null
result="$(mktemp)"
trap 'rm -f "$result"' EXIT
if invoke '{"context":{"requestId":"deployed-abac-negative"},"registrationAge":18,"voteAge":18,"incidentAge":18,"expectedVersion":"2","commandId":"11111111-1111-4111-8111-111111111111"}' \
  sumak.config.v1.ConfigService/UpdateAgeThresholds >"$result" 2>&1; then
  printf 'FAIL: unauthorized deployed ABAC mutation unexpectedly succeeded.\n' >&2
  exit 1
fi
if grep -Eq 'PermissionDenied|PERMISSION_DENIED' "$result"; then
  printf 'PASS: authorized synthetic read succeeded and unauthorized mutation was denied.\n'
else
  printf 'FAIL: deployed ABAC denial was not observed.\n' >&2
  exit 1
fi
