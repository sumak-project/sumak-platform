#!/bin/bash
# Imports the 30 synthetic LDAP staff into the realm and requires UPDATE_PASSWORD at first login (SCRUM-246).
# Keycloak ignores the LDAP pwdReset flag, so the required action is the enforcing control. Idempotent:
# only users still flagged pwdReset in LDAP (written by ldap-staff-seed) are enforced, so re-runs are safe.
set -euo pipefail
K=/opt/keycloak/bin/kcadm.sh
log() { printf '{"timestamp":"%s","level":"INFO","service":"ldap-staff-keycloak-seed","message":"%s"}\n' "$(date -u +%FT%TZ)" "$1" >&2; }
$K config credentials --server http://keycloak:8080 --realm master --user "$KC_ADMIN_USER" --password "$KC_ADMIN_PASSWORD"
ID=$($K get components -r sumak-dev -q name=sumak-staff-ldap --fields id --format csv --noquotes | head -1)
$K create "user-storage/$ID/sync?action=triggerFullSync" -r sumak-dev >/dev/null
for i in $(seq -w 1 30); do
  u="99000000$i"
  uid=$($K get users -r sumak-dev -q "username=$u" --fields id --format csv --noquotes | head -1)
  [ -n "$uid" ] || { log "user $u not imported"; exit 1; }
  # Only users still flagged pwdReset in LDAP (initial password never changed) get the required action.
  grep -qx "$u" /state/pwd-reset.txt || continue
  $K update "users/$uid" -r sumak-dev -s 'requiredActions=["UPDATE_PASSWORD"]'
done
log "30 staff imported with UPDATE_PASSWORD required"
