#!/bin/bash
# Creates the 30 synthetic GAD staff of gad_external.gad_staff_registry in OU=staff (idempotent).
# sAMAccountName = employeeID = national_id; pwdLastSet=0 (AD "must change password at next logon").
# Names come from the same SQL seed that fills the registry (mounted read-only), so both stay aligned.
set -euo pipefail
log() { printf '{"timestamp":"%s","level":"%s","service":"ad-staff-seed","message":"%s"}\n' "$(date -u +%FT%TZ)" "${2:-INFO}" "$1" >&2; }
: "${AD_ADMIN_PASSWORD:?}" "${STAFF_INITIAL_PASSWORD:?}" "${STAFF_REGISTRY_SQL:?}"
DB=/var/lib/samba/private/sam.ldb
BASE=$(ldbsearch -H "$DB" -s base -b "" defaultNamingContext 2>/dev/null | sed -n 's/^defaultNamingContext: //p')
MAIL_DOMAIN=${STAFF_MAIL_DOMAIN:-sumak.invalid}
ldbsearch -H "$DB" -b "OU=staff,$BASE" -s base dn >/dev/null 2>&1 || samba-tool ou create "OU=staff" -H "$DB" >/dev/null
created=0
while IFS="|" read -r id first last; do
  if ldbsearch -H "$DB" -b "OU=staff,$BASE" "(sAMAccountName=$id)" dn 2>/dev/null | grep -q '^dn:'; then continue; fi
  samba-tool user create "$id" "$STAFF_INITIAL_PASSWORD" -H "$DB" --userou=OU=staff --use-username-as-cn \
    --given-name="$first" --surname="$last" --mail-address="$id@$MAIL_DOMAIN" --must-change-at-next-login >/dev/null
  ldbmodify -H "$DB" >/dev/null <<LDIF
dn: CN=$id,OU=staff,$BASE
changetype: modify
add: employeeID
employeeID: $id
LDIF
  created=$((created + 1))
done < <(sed -n "s/^[[:space:]]*('\(99[0-9]\{8\}\)', '\([^']*\)', '\([^']*\)').*/\1|\2|\3/p" "$STAFF_REGISTRY_SQL")
total=$(ldbsearch -H "$DB" -b "OU=staff,$BASE" "(employeeID=99*)" dn 2>/dev/null | grep -c '^dn:')
log "staff seed done: $created created, $total present (expected 30)"
[ "$total" -eq 30 ]
