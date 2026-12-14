# SCRUM-145 promotable-scope integration evidence

## Scope and result

This change creates an explicit Identity PostgreSQL integration task, a
commit-bound evidence runner, and a reusable CI workflow. The implemented SQL
scope executes real PostgreSQL 16 Testcontainers and Flyway migrations for
schema constraints, institutional role seeds, idempotency/outbox atomicity and
rollback, and optimistic concurrency.

**Overall integration gate: `BLOCKED_CONTRACT`.**

The Identity/PostgreSQL component executed successfully. Kafka and RabbitMQ
integration implementations do not exist, so broker execution is `NOT_RUN`
and cannot be represented as an overall integration `PASS`.

## Validation context

- Base commit: `3bc6eec4b4f391ba1b7b1fb6433f929e7f6c40f7`
- Branch: `ci/SCRUM-145-promotable-integration-evidence`
- Executed at: `2026-11-28T14:54:20Z`
- Environment: local Linux workspace with Docker
- Database image: `postgres:16-alpine`
- Dataset: synthetic Identity migrations and test fixtures
- AWS / QA / PROD: not used

## Commands and observed results

| Command | Result |
|---|---|
| `python3 -m unittest tests.test_identity_integration_evidence -v` | PASS — 5 gate-policy tests |
| `python3 -m unittest discover -s tests -v` | PASS — 147 repository tests |
| `./gradlew :services:identity-svc:integrationTest --no-daemon` | PASS — task executed against PostgreSQL Testcontainers; Gradle build successful |
| `./gradlew check --no-daemon` | PASS — build successful; 107 actionable tasks, 29 executed and 78 up-to-date; Identity integration task included |
| `python3 scripts/ci/run_identity_integration_gate.py --root . --source-sha 3bc6eec4b4f391ba1b7b1fb6433f929e7f6c40f7 --evidence /tmp/opencode/identity-integration-evidence-3bc6eec4b4f391ba1b7b1fb6433f929e7f6c40f7.json` | Exit 1, `BLOCKED_CONTRACT`; SQL component `PASS` with exit status 0, broker component `BLOCKED_CONTRACT` / `NOT_RUN` |
| YAML parse of `.github/workflows/promotion-integration-gate.yml` | PASS |
| `git diff --check` | PASS |

The evidence JSON binds the source SHA, exact command, exit status, observed
result, timestamp, PostgreSQL image, and sanitized log reference. The reusable
workflow uploads JSON and log artifacts named with the exact commit SHA even
when the gate fails closed.

## Quality-gate classification

| Gate | Status | Evidence / limitation |
|---|---|---|
| Unit | PASS | Five focused integration-gate policy tests passed. |
| Architecture | PASS | Root Gradle check executed the repository architecture-boundary tasks successfully. |
| Integration | BLOCKED_CONTRACT | Identity/PostgreSQL executed successfully; Kafka/Rabbit coverage is absent and `NOT_RUN`. |
| Contract | NOT_RUN | Official compiler work is tracked separately in blocked SCRUM-144. |
| Security | NOT_RUN | Security evidence is tracked separately; no runtime security claim is made. |
| Load/Stress | NOT_RUN | No load workload was run. |

## Unblocking requirements

1. Implement bounded Kafka and RabbitMQ Testcontainers scenarios for duplicate,
   reorder, replay, DLQ, and crash-resume behavior where applicable.
2. Execute those scenarios for the same source SHA and retain command, image,
   result, and log evidence.
3. Aggregate SQL and broker results only when both are successful; any missing,
   failed, skipped, cancelled, or `NOT_RUN` component remains blocking.

No ignored `docs/` content or QA/PROD configuration was changed.
