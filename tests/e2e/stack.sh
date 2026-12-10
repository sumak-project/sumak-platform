#!/usr/bin/env bash
# Starts or removes the ephemeral test stack. Passwords are random for each "up",
# kept only in tests/e2e/.env (ignored by Git, mode 600) and removed by "down".
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
environment="$here/.env"
compose=(docker compose --env-file "$environment" -f "$here/compose.yaml")

case "${1:-}" in
  up)
    if [[ ! -f "$environment" ]]; then
      (
        umask 077
        for name in POSTGRES_PASSWORD IDENTITY_MIGRATION_PASSWORD IDENTITY_RUNTIME_PASSWORD \
          CONFIG_MIGRATION_PASSWORD CONFIG_RUNTIME_PASSWORD IDENTITY_ADMIN_CLIENT_SECRET \
          DEMO_USER_PASSWORD; do
          printf '%s=%s\n' "$name" "$(openssl rand -hex 24)"
        done > "$environment"
      )
    fi
    # One at a time: the Dockerfiles share one Gradle cache mount.
    for service in keycloak identity-svc config-svc bff-admin api-gateway; do
      "${compose[@]}" build "$service"
    done
    "${compose[@]}" up --detach --wait --wait-timeout 300 api-gateway
    ;;
  logs)
    "${compose[@]}" logs --no-color --timestamps
    ;;
  down)
    if [[ -f "$environment" ]]; then
      "${compose[@]}" down --volumes --remove-orphans
      rm -f "$environment"
    fi
    ;;
  *)
    echo "usage: stack.sh up|logs|down" >&2
    exit 2
    ;;
esac
