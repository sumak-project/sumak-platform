# SCRUM-93: Config PostgreSQL migrations and repository integration

Local run on 2026-11-29, synthetic data in throwaway containers. No AWS access.

| Field | Value |
|---|---|
| Source SHA | `0f618eec521aecaaeac709d61ebf2dee45e918a2` (PR branch commit, before squash merge) |
| Tools | OpenJDK 21.0.13, Gradle 8.14.3, Docker 29.10.1 |
| Images | `postgres:16-alpine`, `apache/kafka:4.1.1` |
| Schema setup | DEV `bootstrap.sql`, then the service `migration` profile (V1, V2) or Flyway on an empty database |

| Command | Result |
|---|---|
| `./gradlew clean :services:config-svc:check -x spotlessCheck --rerun-tasks --no-daemon` | PASS, exit 0, 52 of 52 tasks executed: `integrationTest` 70, `test` 175; 0 failures, 0 errors, 0 skipped |
| `python3 -m unittest discover -s tests` | PASS: 196 run, 1 skipped |

| Criterion | Evidence |
|---|---|
| Migration from scratch | `ConfigSchemaMigrationIT`, `ConfigDatabaseRolesIT` |
| Persisted values; unique, check and overlap violations | `ConfigSchemaMigrationIT`, `ConfigPublicationPersistenceIT` |
| Rollback atomicity with the outbox | `ConfigOutboxIT` |
| Idempotency | `ConfigPublicationPersistenceIT`, `ConfigPublicationConcurrencyIT` |
| Runtime role: no DDL, no other owner database | `ConfigDatabaseRolesIT` |

Limits:

- Spotless is excluded locally (it fails inside a Git worktree); CI runs it;
- the bootstrap default privileges give `config_runtime` data access to
  `flyway_schema_history`;
- QA integration (SCRUM-122), restore checks and AWS execution: `NOT_RUN`.
