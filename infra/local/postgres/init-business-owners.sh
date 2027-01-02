#!/bin/sh
# Owner databases of budget-svc, works-svc, media-svc, registry-svc, vote-eligibility-svc, engagement-svc, vote-ballot-svc and vote-tally-svc (SCRUM-367): same role model as init-owners.sh.
# Idempotent and run on every `up`, so it also covers an existing data volume.
set -eu

log() { printf '{"timestamp":"%s","level":"%s","service":"business-db-init","environment":"local","operation":"init-business-owners","message":"%s"}\n' \
  "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$1" "$2"; }
trap 'status=$?; [ "$status" -eq 0 ] || log ERROR "spatial database bootstrap failed"' EXIT

# Args: database, role prefix, migration password, runtime password. Passwords are passed as psql variables, never logged.
bootstrap() {
  log INFO "ensuring database $1 with roles $2_owner, $2_migration, $2_runtime"
  psql -q -v ON_ERROR_STOP=1 -h postgres -U postgres -d postgres \
    -v db="$1" -v owner="$2_owner" -v mig="$2_migration" -v run="$2_runtime" -v mig_pw="$3" -v run_pw="$4" <<'SQL'
SELECT format('CREATE ROLE %I NOLOGIN', :'owner') WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'owner') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT', :'mig')
  WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'mig') \gexec
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT', :'run')
  WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'run') \gexec
ALTER ROLE :"mig" PASSWORD :'mig_pw';
ALTER ROLE :"run" PASSWORD :'run_pw';
SELECT format('CREATE DATABASE %I OWNER %I', :'db', :'owner') WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'db') \gexec
REVOKE CONNECT, TEMPORARY ON DATABASE :"db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db" TO :"mig", :"run";
GRANT :"owner" TO :"mig";
\connect :db
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"run";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO :"run";
GRANT USAGE, CREATE ON SCHEMA public TO :"owner";
SQL
}

bootstrap sumak_budget_write budget "${BUDGET_MIGRATION_PASSWORD:?}" "${BUDGET_RUNTIME_PASSWORD:?}"
bootstrap sumak_works_write works "${WORKS_MIGRATION_PASSWORD:?}" "${WORKS_RUNTIME_PASSWORD:?}"
bootstrap sumak_media media "${MEDIA_MIGRATION_PASSWORD:?}" "${MEDIA_RUNTIME_PASSWORD:?}"
bootstrap sumak_registry registry "${REGISTRY_MIGRATION_PASSWORD:?}" "${REGISTRY_RUNTIME_PASSWORD:?}"
bootstrap sumak_vote_eligibility vote_eligibility "${VOTE_ELIGIBILITY_MIGRATION_PASSWORD:?}" "${VOTE_ELIGIBILITY_RUNTIME_PASSWORD:?}"
bootstrap sumak_engagement engagement "${ENGAGEMENT_MIGRATION_PASSWORD:?}" "${ENGAGEMENT_RUNTIME_PASSWORD:?}"
bootstrap sumak_vote_ballot ballot "${BALLOT_MIGRATION_PASSWORD:?}" "${BALLOT_RUNTIME_PASSWORD:?}"
bootstrap sumak_vote_tally vote_tally "${VOTE_TALLY_MIGRATION_PASSWORD:?}" "${VOTE_TALLY_RUNTIME_PASSWORD:?}"
log INFO "business owner databases ready"
