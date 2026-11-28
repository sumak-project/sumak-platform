# SCRUM-75 Identity concurrent-revocation evidence

## Scope and result

This bounded change implements role-assignment revocation in the Identity
domain and persists assignments through the Identity-owned PostgreSQL adapter.
A revoked assignment immediately stops authorizing its synthetic account.
Repeated domain revocation is idempotent, and simultaneous database revocation
attempts apply the state transition exactly once.

**Concurrent revocation scope: `PASS`.**

**Numeric load/stress and capacity scope: `NOT_RUN`.**

No approved Identity-specific load threshold, sized performance environment, or
reproducible load dataset was available. The executed concurrency tests do not
establish throughput, latency, concurrent-user, or platform-capacity claims and
cannot satisfy the DEV-to-QA load/stress gate.

## Validation context

- Base commit: `a26acadf6405fa9296797079a5db5639b5196e67`
- Branch: `test/SCRUM-75-identity-concurrent-revocation`
- Database: real PostgreSQL `postgres:16-alpine` through Testcontainers
- Dataset: synthetic account, role, scope, issuer, and subject references
- AWS / QA / PROD / personal data: not used

## Commands and observed results

| Command | Result |
|---|---|
| `./gradlew :services:identity-svc:test --tests '*RoleRevocationAuthorizationTest' --no-daemon` | PASS — revocation immediately denied scoped authorization and replay did not increment the aggregate version |
| `./gradlew :services:identity-svc:integrationTest --tests '*IdentityOptimisticConcurrencyIT.jdbcRepositoryPersistsReloadsAndRevokesRoleAssignment' --no-daemon` | PASS — assignment persisted, reloaded, revoked, and remained denied |
| `./gradlew :services:identity-svc:integrationTest --tests '*IdentityOptimisticConcurrencyIT.simultaneousRoleRevocationsApplyExactlyOnce' --no-daemon` | PASS — two simultaneous attempts produced one applied transition and one no-op; row version advanced once |
| `python3 -m unittest discover -s tests -v` | PASS — 156 repository policy tests |
| `./gradlew check --no-daemon` | PASS — 107 actionable tasks in a normal local validation clone based on `dev` |
| `git diff --check` | PASS |

Spotless/JGit does not discover the repository through this linked worktree's
`.git` indirection. The complete Gradle check was therefore executed against
the same changed files in a normal local validation clone; CI must still pass
against the committed source SHA.

## Remaining blockers

Load/stress remains `NOT_RUN` until an approved environment, synthetic dataset,
load profile, and measurable Identity thresholds exist. This evidence does not
authorize QA or PROD promotion and makes no 5,000-user or 100,000-user claim.
