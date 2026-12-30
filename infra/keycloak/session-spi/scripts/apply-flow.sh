#!/bin/bash
# SCRUM-261: wires the "sumak-single-session" authenticator into a realm with kcadm. Idempotent and non-destructive:
# it creates the browser flow `sumak-admin-browser` once (username/password + single-session step, no SSO-cookie shortcut), keeps
# its client id in the authenticator config and binds the flow to ONE client only (browser flow override), so no
# other client changes. It never touches users or sessions. Works on a new or an existing realm (the realm import
# only runs when the realm does not exist).
#
# Environment (no defaults for environment-specific values except the local realm):
#   KEYCLOAK_URL (default http://keycloak:8080), KC_ADMIN_USER, KC_ADMIN_PASSWORD,
#   SESSION_REALM (default sumak-dev), SESSION_PROTECTED_CLIENT_ID (required).
# Uses kcadm.sh from /opt/keycloak/bin (run it inside a Keycloak image) or KCADM.
set -euo pipefail
K="${KCADM:-/opt/keycloak/bin/kcadm.sh}"
URL="${KEYCLOAK_URL:-http://keycloak:8080}"
R="${SESSION_REALM:-sumak-dev}"
CLIENT="${SESSION_PROTECTED_CLIENT_ID:?SESSION_PROTECTED_CLIENT_ID is required}"
FLOW=sumak-admin-browser
FORMS=sumak-admin-browser-forms
CFG=sumak-single-session-config
log() { printf '{"timestamp":"%s","level":"%s","service":"keycloak-session-flow","operation":"apply_flow","message":"%s"}\n' "$(date -u +%FT%TZ)" "${2:-INFO}" "$1" >&2; }

# Keycloak can answer the first admin token request with HTTP 401 while starved of CPU (the token transaction is aborted): retry the login.
kc_login() {
  for i in $(seq 1 30); do
    if $K config credentials --server "$URL" --realm master --user "$KC_ADMIN_USER" --password "$KC_ADMIN_PASSWORD" >/dev/null; then return 0; fi
    printf '{"timestamp":"%s","level":"WARN","service":"keycloak-session-flow","message":"admin login not accepted yet, attempt %s of 30"}\n' "$(date -u +%FT%TZ)" "$i" >&2
    sleep 3
  done
  printf '{"timestamp":"%s","level":"ERROR","service":"keycloak-session-flow","message":"admin login failed after 30 attempts"}\n' "$(date -u +%FT%TZ)" >&2
  return 1
}
kc_login

# Prints the id of an execution of a flow by provider id or display name (empty when absent).
execution_id() { # flow match
  $K get "authentication/flows/$1/executions" -r "$R" --fields id,providerId,displayName --format csv --noquotes \
    | { grep -E ",$2(,|$)|,$2$" || true; } | head -1 | cut -d, -f1
}
set_requirement() { # flow execution-id requirement
  $K update "authentication/flows/$1/executions" -r "$R" -b "{\"id\":\"$2\",\"requirement\":\"$3\"}"
}

flow_id=$($K get authentication/flows -r "$R" --fields id,alias --format csv --noquotes | { grep ",$FLOW$" || true; } | cut -d, -f1)
if [ -z "$flow_id" ]; then
  flow_id=$($K create authentication/flows -r "$R" -s alias="$FLOW" -s providerId=basic-flow -s topLevel=true -s builtIn=false \
    -s description="SUMAK admin browser flow: one session per administrator (SCRUM-261)" -i)
  $K create "authentication/flows/$FLOW/executions/flow" -r "$R" -s alias="$FORMS" -s type=basic-flow -s provider=registration-page-form >/dev/null
  set_requirement "$FLOW" "$(execution_id "$FLOW" "$FORMS")" ALTERNATIVE
  $K create "authentication/flows/$FORMS/executions/execution" -r "$R" -s provider=auth-username-password-form >/dev/null
  set_requirement "$FORMS" "$(execution_id "$FORMS" auth-username-password-form)" REQUIRED
  $K create "authentication/flows/$FORMS/executions/execution" -r "$R" -s provider=sumak-single-session >/dev/null
  set_requirement "$FORMS" "$(execution_id "$FORMS" sumak-single-session)" REQUIRED
  log "flow $FLOW created"
else
  log "flow $FLOW already exists"
fi

# The SSO cookie must not skip the single-session step: a reload in a replaced browser would sign in silently and
# leave two live sessions. Flows created before this fix still hold the cookie execution, so it is disabled here.
cookie_exec=$(execution_id "$FLOW" auth-cookie)
if [ -n "$cookie_exec" ]; then
  set_requirement "$FLOW" "$cookie_exec" DISABLED
  log "cookie shortcut disabled in $FLOW"
fi

step=$(execution_id "$FORMS" sumak-single-session)
[ -n "$step" ] || { log "single-session step missing in $FORMS (is the provider jar installed?)" ERROR; exit 1; }
cfg_id=$($K get "authentication/executions/$step" -r "$R" --fields authenticationConfig --format csv --noquotes | tr -d '\r' || true)
if [ -n "$cfg_id" ]; then
  $K update "authentication/config/$cfg_id" -r "$R" -s "alias=$CFG" -s "config.client_id=$CLIENT"
else
  $K create "authentication/executions/$step/config" -r "$R" -s "alias=$CFG" -s "config.client_id=$CLIENT" >/dev/null
fi

client_uuid=$($K get clients -r "$R" -q "clientId=$CLIENT" --fields id --format csv --noquotes | tr -d '\r' | head -1)
[ -n "$client_uuid" ] || { log "client to protect not found in realm $R" ERROR; exit 1; }
$K update "clients/$client_uuid" -r "$R" -s "authenticationFlowBindingOverrides.browser=$flow_id"
log "single admin session active for the configured client"
