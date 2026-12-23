#!/usr/bin/env bash
# Terraform needs the named PROD profile, including for its S3 backend.
set -euo pipefail
test "$(findmnt -n -o FSTYPE -T /dev/shm)" = tmpfs
AWS_SHARED_CREDENTIALS_FILE="$(mktemp /dev/shm/sumak-profile.XXXXXXXX)"
export AWS_SHARED_CREDENTIALS_FILE
trap 'rm -f "$AWS_SHARED_CREDENTIALS_FILE"' EXIT
printf '[%s]\naws_access_key_id=%s\naws_secret_access_key=%s\naws_session_token=%s\n' \
  "$AWS_PROFILE" "${KEY_ID:?}" "${SECRET_KEY:?}" "${SESSION_TOKEN:?}" > "$AWS_SHARED_CREDENTIALS_FILE"
[[ "$(aws sts get-caller-identity --query Account --output text)" == "${EXPECTED_ACCOUNT:?}" ]]
echo "AWS_SHARED_CREDENTIALS_FILE=$AWS_SHARED_CREDENTIALS_FILE" >> "$GITHUB_ENV"
printf '{"timestamp":"%s","level":"INFO","service":"sumak-cd","version":"1","environment":"prod","operation":"cd.profile","message":"Profile verified","correlation_id":"%s","trace_id":null,"span_id":null}\n' \
  "$(date -u +%FT%TZ)" "$GITHUB_RUN_ID"
trap - EXIT
