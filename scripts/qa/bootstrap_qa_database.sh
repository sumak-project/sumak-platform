#!/usr/bin/env bash
# One-time provisioning of the QA database owners, logins and secret values.
# Requires: AWS_PROFILE for QA, jq, docker, an SSM port forward from
# 127.0.0.1:${DB_LOCAL_PORT} to ${DB_HOST}:5432, and RDS_CA pointing to the
# AWS RDS CA bundle. Passwords stay in memory-backed files that are removed on
# exit; nothing secret is printed or passed on a command line.
set -euo pipefail

: "${DB_HOST:?}" "${DB_LOCAL_PORT:?}" "${RDS_CA:?}" "${MASTER_SECRET_ARN:?}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
[[ "$(aws sts get-caller-identity --query Account --output text)" == 183172833766 ]] || {
  echo "not the QA account" >&2; exit 1; }

umask 077
work="$(mktemp -d /dev/shm/sumak-db.XXXXXX)"
trap 'rm -rf "$work"' EXIT
roles=(identity-migration identity-runtime config-migration config-runtime
  citizen-migration citizen-runtime notification-migration notification-runtime)

{
  echo '\set ON_ERROR_STOP on'
  for role in "${roles[@]}"; do
    openssl rand -hex 32 | tr -d '\n' > "$work/$role"
    printf '\\set %s_password `cat /secrets/%s`\n' "${role//-/_}" "$role"
  done
  echo '\i /sql/bootstrap.sql'
} > "$work/run.sql"

aws secretsmanager get-secret-value --secret-id "$MASTER_SECRET_ARN" \
  --query SecretString --output text |
  jq -r --arg port "$DB_LOCAL_PORT" \
    '"*:\($port):*:\(.username):" + (.password | gsub("\\\\"; "\\\\") | gsub(":"; "\\:"))' \
    > "$work/pgpass"

# verify-full checks the RDS certificate name, so the name resolves to the tunnel.
docker run --rm -i --network host --user "$(id -u):$(id -g)" \
  --add-host "$DB_HOST:127.0.0.1" \
  -v "$work:/secrets:ro" -v "$RDS_CA:/ca.pem:ro" \
  -v "$root/infra/accounts/sumak-qa/us-east-1/qa/postgresql/bootstrap.sql:/sql/bootstrap.sql:ro" \
  -e PGPASSFILE=/secrets/pgpass \
  postgres:16-alpine psql --quiet \
  "host=$DB_HOST port=$DB_LOCAL_PORT dbname=postgres user=sumak_admin sslmode=verify-full sslrootcert=/ca.pem" \
  -f /secrets/run.sql

for role in "${roles[@]}"; do
  aws secretsmanager put-secret-value --secret-id "rds-core-qa/$role" \
    --secret-string "file://$work/$role" --query Name --output text
done
