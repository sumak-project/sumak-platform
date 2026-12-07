#!/bin/sh
# Synthetic GAD staff in the local LDAP stand-in (SCRUM-246). Idempotent; local only.
# uid = national_id of gad_external.gad_staff_registry (9900000001..9900000030, province 99 = not real).
# Every user gets the local initial password and pwdReset=TRUE (OpenLDAP ppolicy), so the first login
# must change it. The password comes from the environment and is never committed.
set -eu
log() { printf '{"timestamp":"%s","level":"INFO","service":"ldap-staff-seed","message":"%s"}\n' "$(date -u +%FT%TZ)" "$1" >&2; }
BASE=dc=sumak,dc=local
H=ldap://openldap:389
ADMIN="-x -H $H -D cn=admin,$BASE -w $LDAP_ADMIN_PASSWORD"
CFG="-x -H $H -D cn=admin,cn=config -w ${LDAP_CONFIG_PASSWORD:-config}"

# 1. ppolicy overlay on the main database (once).
if ! ldapsearch $CFG -b cn=config "(olcOverlay=ppolicy)" dn 2>/dev/null | grep -q '^dn: olcOverlay'; then
  if ! ldapsearch $CFG -b cn=config -s sub "(objectClass=olcModuleList)" olcModuleLoad | grep -q "ppolicy"; then
    ldapadd $CFG >/dev/null <<LDIF
dn: cn=module{0},cn=config
changetype: modify
add: olcModuleLoad
olcModuleLoad: ppolicy
LDIF
  fi
  ldapadd -c $ADMIN >/dev/null 2>&1 <<LDIF || true
dn: ou=policies,$BASE
objectClass: organizationalUnit
ou: policies

dn: cn=default,ou=policies,$BASE
objectClass: device
objectClass: pwdPolicy
cn: default
pwdAttribute: 2.5.4.35
pwdMustChange: TRUE
pwdAllowUserChange: TRUE
pwdMinLength: 8
LDIF
  DB=$(ldapsearch $CFG -b cn=config "(olcSuffix=$BASE)" dn | sed -n 's/^dn: //p' | head -1)
  ldapadd $CFG >/dev/null <<LDIF
dn: olcOverlay=ppolicy,$DB
objectClass: olcOverlayConfig
objectClass: olcPPolicyConfig
olcOverlay: ppolicy
olcPPolicyDefault: cn=default,ou=policies,$BASE
olcPPolicyUseLockout: FALSE
LDIF
  log "ppolicy overlay enabled"
fi

# 2. 30 staff users with pwdReset (skipped when they already exist).
i=1
while [ "$i" -le 30 ]; do
  uid=$(printf '99%08d' "$i")
  dn="uid=$uid,ou=staff,$BASE"
  if ! ldapsearch $ADMIN -b "$dn" -s base dn >/dev/null 2>&1; then
    ldapadd $ADMIN >/dev/null <<LDIF
dn: $dn
objectClass: inetOrgPerson
uid: $uid
cn: Staff $uid
sn: Prueba
mail: $uid@sumak.invalid
LDIF
    ldappasswd $ADMIN -s "$STAFF_INITIAL_PASSWORD" "$dn" >/dev/null
    ldapmodify $ADMIN >/dev/null <<LDIF
dn: $dn
changetype: modify
add: pwdReset
pwdReset: TRUE
LDIF
  fi
  i=$((i + 1))
done
# Users whose pwdReset is still TRUE have not changed the initial password: the Keycloak seed enforces on them.
ldapsearch $ADMIN -b "ou=staff,$BASE" "(pwdReset=TRUE)" uid | sed -n 's/^uid: //p' > /state/pwd-reset.txt
log "30 synthetic staff ready with pwdReset"
