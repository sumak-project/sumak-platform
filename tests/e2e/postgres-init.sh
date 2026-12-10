#!/bin/sh
# Runs the DEV database bootstrap with the passwords generated for this run.
set -eu
psql --quiet -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres \
  -v identity_migration_password="$IDENTITY_MIGRATION_PASSWORD" \
  -v identity_runtime_password="$IDENTITY_RUNTIME_PASSWORD" \
  -v config_migration_password="$CONFIG_MIGRATION_PASSWORD" \
  -v config_runtime_password="$CONFIG_RUNTIME_PASSWORD" \
  -f /sql/bootstrap.sql
