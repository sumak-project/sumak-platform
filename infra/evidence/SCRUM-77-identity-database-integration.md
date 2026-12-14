# SCRUM-77: Identity PostgreSQL migrations and repository integration

Local run on 2026-11-29, synthetic data in throwaway containers. No AWS access.

| Field | Value |
|---|---|
| Source SHA | `20fa1d8fc850b3afa190f97c236728f56894539a` (PR branch commit, before squash merge) |
| Tools | OpenJDK 21.0.13, Gradle 8.14.3, Docker 29.10.1 |
| Images | `postgres:16-alpine`, `apache/kafka:4.1.1` |

| Command | Result |
|---|---|
| `./gradlew :services:identity-svc:check -x spotlessCheck --rerun-tasks --no-daemon` (same tree, before commit) | PASS: `test` 469, `integrationTest` 80; 0 failures, 0 errors, 0 skipped |
| `./gradlew clean`, then `python3 scripts/ci/run_identity_integration_gate.py --root . --source-sha 20fa1d8fc850b3afa190f97c236728f56894539a --evidence <json>` | PASS, exit 0, `integrationTest` executed (not up to date): identity-svc 80, config-svc 69; 0 failures, 0 errors, 0 skipped |
| `python3 -m unittest discover -s tests` | PASS: 196 run, 1 skipped |

Covered by the Identity `*IT` classes: empty-database migration and upgrade of a
populated V2 database (`IdentitySchemaMigrationIT`), repositories for accounts,
roles, status, staff link and outbox relay, and runtime-role and cross-database
denial (`IdentityDatabaseRolesIT`).

Limits:

- the gate JSON and logs are local files and are not committed;
- Spotless is excluded locally (it fails inside a Git worktree); CI runs it;
- RabbitMQ has no Identity adapter and was not tested;
- QA integration (SCRUM-122), restore checks and AWS execution: `NOT_RUN`.
