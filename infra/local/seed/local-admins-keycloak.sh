#!/bin/bash
# Synthetic local administrators (cedula as username). Idempotent; local only, throwaway password.
# Usage (inside the Keycloak image): called by the local-admin-keycloak-seed one-shot service.
set -euo pipefail
K=/opt/keycloak/bin/kcadm.sh
log() { printf '{"timestamp":"%s","level":"INFO","service":"local-admin-seed","message":"%s"}\n' "$(date -u +%FT%TZ)" "$1" >&2; }
# Keycloak can answer the first admin token request with HTTP 401 while starved of CPU (the token transaction is aborted): retry the login.
kc_login() {
  for i in $(seq 1 30); do
    if $K config credentials --server http://keycloak:8080 --realm master --user "$KC_ADMIN_USER" --password "$KC_ADMIN_PASSWORD" >/dev/null; then return 0; fi
    printf '{"timestamp":"%s","level":"WARN","service":"local-admin-seed","message":"admin login not accepted yet, attempt %s of 30"}\n' "$(date -u +%FT%TZ)" "$i" >&2
    sleep 3
  done
  printf '{"timestamp":"%s","level":"ERROR","service":"local-admin-seed","message":"admin login failed after 30 attempts"}\n' "$(date -u +%FT%TZ)" >&2
  return 1
}
kc_login
# Partial import keeps the fixed ids: the id is also the identity_account subject (see local-admins-identity.sql).
cat > /tmp/admins.json <<JSON
{"ifResourceExists": "SKIP", "users": [
 {"id": "00000000-0000-4000-8000-0000000000c1", "username": "1710034065", "enabled": true, "emailVerified": true,
  "firstName": "Lenin", "lastName": "Prueba", "email": "1710034065@example.invalid"},
 {"id": "00000000-0000-4000-8000-0000000000c2", "username": "1710034073", "enabled": true, "emailVerified": true,
  "firstName": "María", "lastName": "Prueba", "email": "1710034073@example.invalid"}
]}
JSON
# A previous run may have created these usernames with random ids: remove them (synthetic data only).
for cedula in 1710034065 1710034073; do
  id=$($K get users -r sumak-dev -q "username=$cedula" --fields id,username --format csv --noquotes | { grep ",$cedula$" || true; } | cut -d, -f1)
  case "$id" in ""|00000000-0000-4000-8000-0000000000c[12]) ;; *) $K delete "users/$id" -r sumak-dev; log "removed user with a random id" ;; esac
done
$K create partialImport -r sumak-dev -f /tmp/admins.json -o >/dev/null
for cedula in 1710034065 1710034073; do
  $K set-password -r sumak-dev --username "$cedula" --new-password "$ADMIN_TEST_PASSWORD"
done
log "local administrators ready"
