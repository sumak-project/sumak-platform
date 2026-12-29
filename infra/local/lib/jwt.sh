#!/usr/bin/env bash
# JWT claim reader for the local scripts (SCRUM-394). Needs lib/log.sh. Never logs the token or a claim value.
# base64url payloads come without padding; the padding is derived from the length, so the result does not depend on
# how strict the installed base64 decoder is about trailing characters.

# Usage: jwt_claim <jwt> <claim>; prints a string claim of the payload. Returns 1 when it cannot be read.
jwt_claim() {
  local payload value
  payload=$(cut -d. -f2 <<<"${1:-}" | tr '_-' '/+')
  case $((${#payload} % 4)) in
    2) payload+="==" ;;
    3) payload+="=" ;;
    1) log_warn "JWT payload has an impossible length; claim '${2:-}' not read" JWT_UNREADABLE; return 1 ;;
  esac
  if [ -z "$payload" ]; then
    log_warn "JWT has no payload; claim '${2:-}' not read" JWT_UNREADABLE
    return 1
  fi
  value=$(printf '%s' "$payload" | base64 -d 2>/dev/null | grep -o "\"${2:-}\":\"[^\"]*\"" | head -1 | cut -d'"' -f4)
  if [ -z "$value" ]; then
    log_warn "JWT claim '${2:-}' is missing or unreadable" JWT_UNREADABLE
    return 1
  fi
  log_debug "JWT claim '${2:-}' read"
  printf '%s\n' "$value"
}
