#!/bin/sh
# One database per service owner; owner role NOLOGIN, plus migration and runtime roles that can connect only to
# their own database (no cross-owner access). Runs once on a fresh volume. Synthetic local credentials from .env.
set -eu

log() { printf '{"timestamp":"%s","level":"%s","service":"postgres-init","environment":"local","operation":"init-owners","message":"%s"}\n' \
  "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "$2"; }

for owner in identity citizen notification config; do
  upper=$(echo "$owner" | tr '[:lower:]' '[:upper:]')
  eval "mig_pw=\${${upper}_MIGRATION_PASSWORD}"
  eval "run_pw=\${${upper}_RUNTIME_PASSWORD}"
  db="sumak_${owner}"
  log INFO "creating database ${db} with roles ${owner}_owner, ${owner}_migration, ${owner}_runtime"
  psql -v ON_ERROR_STOP=1 -U postgres -d postgres \
    -v owner="${owner}_owner" -v mig="${owner}_migration" -v run="${owner}_runtime" \
    -v mig_pw="$mig_pw" -v run_pw="$run_pw" -v db="$db" <<'SQL'
CREATE ROLE :"owner" NOLOGIN;
GRANT :"owner" TO CURRENT_USER WITH INHERIT TRUE, SET TRUE;
CREATE ROLE :"mig" LOGIN PASSWORD :'mig_pw' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE ROLE :"run" LOGIN PASSWORD :'run_pw' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
CREATE DATABASE :"db" OWNER :"owner";
REVOKE CONNECT, TEMPORARY ON DATABASE :"db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO :"mig", :"run";
GRANT :"owner" TO :"mig";
\connect :db
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"run";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO :"run";
GRANT USAGE, CREATE ON SCHEMA public TO :"owner";
SQL
done
log INFO "all owner databases created"
