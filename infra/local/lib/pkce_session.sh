#!/usr/bin/env bash
# SCRUM-261 check helpers: real browser-style PKCE sign-ins with curl (one cookie jar = one browser).
# Needs: curl, openssl, KEYCLOAK_PORT, KEYCLOAK_ADMIN_USER/PASSWORD, LOCAL_ADMIN_PASSWORD (from .env). No secrets are printed.
KC_BASE="http://127.0.0.1:${KEYCLOAK_PORT:-18080}"
KC_REALM="${SESSION_REALM:-sumak-dev}"
KC_CLIENT="${ADMIN_WEB_CLIENT_ID:-sumak-local-cli}"
KC_REDIRECT="http://localhost:5173/"
SESSION_ADMIN_USER_ID="${SESSION_ADMIN_USER_ID:-00000000-0000-4000-8000-0000000000c1}"   # demo administrator 1710034065
SESSION_ADMIN_USERNAME="${SESSION_ADMIN_USERNAME:-1710034065}"

_html_action() { grep -o 'action="[^"]*"' | head -1 | sed 's/^action="//; s/"$//; s/&amp;/\&/g'; }

# pkce_login <jar> : opens the login page, posts the demo admin credentials. Sets PKCE_VERIFIER and PKCE_STATE
# (code = signed in, confirm = confirmation page shown, denied = error redirect, other = unexpected),
# PKCE_ACTION (confirmation form) and PKCE_CODE.
pkce_login() {
  local jar="$1" challenge page action
  PKCE_VERIFIER=$(openssl rand -hex 32); PKCE_STATE=other; PKCE_CODE=; PKCE_ACTION=
  challenge=$(printf '%s' "$PKCE_VERIFIER" | openssl dgst -sha256 -binary | openssl base64 -A | tr '+/' '-_' | tr -d '=')
  page=$(curl -fsS -c "$jar" -b "$jar" "$KC_BASE/realms/$KC_REALM/protocol/openid-connect/auth?client_id=$KC_CLIENT&response_type=code&scope=openid&redirect_uri=$KC_REDIRECT&code_challenge=$challenge&code_challenge_method=S256") || return 1
  action=$(printf '%s' "$page" | _html_action)
  [ -n "$action" ] || return 1
  page=$(curl -sS -i -c "$jar" -b "$jar" --data-urlencode "username=$SESSION_ADMIN_USERNAME" --data-urlencode "password=${LOCAL_ADMIN_PASSWORD:-sumak123}" "$action")
  _pkce_classify "$page"
}
_pkce_classify() {
  local loc
  if printf '%s' "$1" | grep -q 'id="kc-session-confirm-form"'; then
    PKCE_STATE=confirm; PKCE_ACTION=$(printf '%s' "$1" | _html_action)
  else
    loc=$(printf '%s' "$1" | tr -d '\r' | grep -i '^location:' | head -1)
    PKCE_CODE=$(printf '%s' "$loc" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p')
    if [ -n "$PKCE_CODE" ]; then PKCE_STATE=code; elif printf '%s' "$loc" | grep -q 'error='; then PKCE_STATE=denied; fi
  fi
}
# pkce_silent <jar> : succeeds when an authorization request with this browser's cookies signs in WITHOUT credentials
# (the SSO-cookie shortcut). The single-admin-session flow must never allow it.
pkce_silent() {
  local jar="$1" challenge loc
  challenge=$(printf '%s' "$(openssl rand -hex 32)" | openssl dgst -sha256 -binary | openssl base64 -A | tr '+/' '-_' | tr -d '=')
  loc=$(curl -sS -i -b "$jar" "$KC_BASE/realms/$KC_REALM/protocol/openid-connect/auth?client_id=$KC_CLIENT&response_type=code&scope=openid&redirect_uri=$KC_REDIRECT&code_challenge=$challenge&code_challenge_method=S256" | tr -d '\r' | grep -i '^location:' | head -1)
  printf '%s' "$loc" | grep -q '[?&]code='
}
# pkce_answer <jar> continue|cancel : answers the confirmation page.
pkce_answer() {
  local jar="$1" choice="$2" page
  page=$(curl -sS -i -c "$jar" -b "$jar" --data-urlencode "$choice=1" "$PKCE_ACTION")
  _pkce_classify "$page"
}
# pkce_refresh_token : exchanges PKCE_CODE and prints the refresh token (callers never log it).
pkce_refresh_token() {
  curl -fsS -d grant_type=authorization_code -d "client_id=$KC_CLIENT" -d "code=$PKCE_CODE" -d "code_verifier=$PKCE_VERIFIER" \
    --data-urlencode "redirect_uri=$KC_REDIRECT" "$KC_BASE/realms/$KC_REALM/protocol/openid-connect/token" \
    | sed -n 's/.*"refresh_token":"\([^"]*\)".*/\1/p'
}
# refresh_works <refresh_token> : exit 0 when Keycloak still accepts it.
refresh_works() {
  curl -fsS -o /dev/null -d grant_type=refresh_token -d "client_id=$KC_CLIENT" --data-urlencode "refresh_token=$1" \
    "$KC_BASE/realms/$KC_REALM/protocol/openid-connect/token"
}
_admin_token() {
  curl -fsS -d grant_type=password -d client_id=admin-cli -d "username=$KEYCLOAK_ADMIN_USER" --data-urlencode "password=$KEYCLOAK_ADMIN_PASSWORD" \
    "$KC_BASE/realms/master/protocol/openid-connect/token" | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p'
}
# admin_sessions : number of sessions of the demo administrator in the protected client.
admin_sessions() {
  local t; t=$(_admin_token) || return 1
  curl -fsS -H "Authorization: Bearer $t" "$KC_BASE/admin/realms/$KC_REALM/users/$SESSION_ADMIN_USER_ID/sessions" | { grep -o "\"$KC_CLIENT\"" || true; } | wc -l
}
admin_clear_sessions() {
  local t; t=$(_admin_token) || return 1
  curl -fsS -o /dev/null -X POST -H "Authorization: Bearer $t" "$KC_BASE/admin/realms/$KC_REALM/users/$SESSION_ADMIN_USER_ID/logout"
}
