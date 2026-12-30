#!/bin/bash
# Imports the 30 synthetic AD staff into the realm through the LDAP federation full sync (SCRUM-246).
# First-login enforcement needs no script: the AD pwdLastSet=0 flag is read by the federation's
# "MSAD account controls" mapper, which requires UPDATE_PASSWORD. Idempotent.
set -euo pipefail
K=/opt/keycloak/bin/kcadm.sh
log() { printf '{"timestamp":"%s","level":"INFO","service":"ad-staff-keycloak-seed","message":"%s"}\n' "$(date -u +%FT%TZ)" "$1" >&2; }
# Keycloak can answer the first admin token request with HTTP 401 while starved of CPU (the token transaction is aborted): retry the login.
kc_login() {
  for i in $(seq 1 30); do
    if $K config credentials --server http://keycloak:8080 --realm master --user "$KC_ADMIN_USER" --password "$KC_ADMIN_PASSWORD" >/dev/null; then return 0; fi
    printf '{"timestamp":"%s","level":"WARN","service":"ad-staff-keycloak-seed","message":"admin login not accepted yet, attempt %s of 30"}\n' "$(date -u +%FT%TZ)" "$i" >&2
    sleep 3
  done
  printf '{"timestamp":"%s","level":"ERROR","service":"ad-staff-keycloak-seed","message":"admin login failed after 30 attempts"}\n' "$(date -u +%FT%TZ)" >&2
  return 1
}
kc_login
ID=$($K get components -r sumak-dev -q name=sumak-staff-ad --fields id --format csv --noquotes | head -1)
$K create "user-storage/$ID/sync?action=triggerFullSync" -r sumak-dev >/dev/null
n=$($K get users -r sumak-dev -q "username=99000000" --fields username --format csv --noquotes | wc -l)
log "AD staff full sync triggered; matching users in realm: $n"
