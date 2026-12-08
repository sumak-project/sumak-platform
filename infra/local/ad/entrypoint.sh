#!/bin/bash
# Provisions (once) and runs a single-node Samba AD DC with LDAPS, then seeds the synthetic GAD staff.
# Everything comes from the environment: AD_REALM, AD_DOMAIN, AD_ADMIN_PASSWORD, AD_HOSTNAME, AD_TLS_SAN.
set -euo pipefail
log() { printf '{"timestamp":"%s","level":"%s","service":"ad-dc","message":"%s"}\n' "$(date -u +%FT%TZ)" "${2:-INFO}" "$1" >&2; }
: "${AD_REALM:?}" "${AD_DOMAIN:?}" "${AD_ADMIN_PASSWORD:?}"
HOST=${AD_HOSTNAME:-$(hostname -s)}
SAN=${AD_TLS_SAN:-DNS:$HOST,DNS:localhost}
TLS=/etc/sumak-ad/tls      # key + certificate (private volume)
TRUST=/etc/sumak-ad/trust  # public certificate only, shared read-only with Keycloak

# 1. Self-signed LDAPS certificate, generated once into the volumes.
if [ ! -s "$TLS/ad.crt" ]; then
  openssl req -x509 -newkey rsa:2048 -nodes -days 3650 -keyout "$TLS/ad.key" -out "$TLS/ad.crt" \
    -subj "/CN=$HOST" -addext "subjectAltName=$SAN" 2>/dev/null
  chmod 0600 "$TLS/ad.key"
  log "self-signed LDAPS certificate generated (SAN $SAN)"
fi
cp "$TLS/ad.crt" "$TRUST/ad-ca.crt"; chmod 0644 "$TRUST/ad-ca.crt"

# 2. Domain provisioning (once; persisted in the samba volume).
if [ ! -s /var/lib/samba/private/sam.ldb ]; then
  rm -f /etc/samba/smb.conf
  samba-tool domain provision --realm="$AD_REALM" --domain="$AD_DOMAIN" --adminpass="$AD_ADMIN_PASSWORD" \
    --server-role=dc --dns-backend=SAMBA_INTERNAL --use-rfc2307 --host-name="$HOST" --option="posix:eadb = /var/lib/samba/eadb.tdb" >/dev/null
  log "domain $AD_REALM provisioned"
fi
cp /var/lib/samba/private/krb5.conf /etc/krb5.conf
# Local policy only: complexity off so the synthetic initial password works; the first-login change is still forced.
samba-tool domain passwordsettings set --complexity=off --min-pwd-length=8 --min-pwd-age=0 >/dev/null

# 3. LDAPS settings (idempotent rewrite of the [global] block).
sed -i '/^\s*\(tls \(enabled\|keyfile\|certfile\|cafile\)\|dns update command\)\b/d' /etc/samba/smb.conf
sed -i "/^\[global\]/a\\
\ttls enabled = yes\n\ttls keyfile = $TLS/ad.key\n\ttls certfile = $TLS/ad.crt\n\ttls cafile = $TLS/ad.crt\n\tdns update command = /bin/true" /etc/samba/smb.conf

# 4. Synthetic staff (offline against sam.ldb; skips existing users).
/opt/sumak-ad/seed-staff.sh

log "starting samba AD DC"
exec samba -i -M single
