# ADR-0015: Environment parity, topology as configuration, and how a change is verified and promoted from QA to PROD

- **Record status:** `Accepted` for the principles (2026-12-07, decided by the user); items marked `Proposed` need approval or measurement.
- **Decision date:** 2026-12-07
- **Jira:** SCRUM-232 (https://sumak-project.atlassian.net/browse/SCRUM-232); follow-ups listed in `architecture/architecture-overview.md` section 8
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0009 (local DEV, same digest promotion), ADR-0012, ADR-0013, ADR-0008 (OpenTelemetry), `AGENTS.md` ("Git and environments"), `.opencode/skills/sumak-quality-gate/SKILL.md`
- **Runtime evidence:** none. No `qa` to `prod` workflow exists yet (CLAUDE.md state snapshot); nothing below is implemented or executed.

## Context

- The user asked how tests and promotion work if QA and PROD have different resources, and how to know that PROD will work when QA passed.
- Project rules (`AGENTS.md`): code reaches `qa` and `prod` only through promotion PRs with manual approval; promote the same reviewed commit and image digest; never skip an environment or a failed or `NOT_RUN` gate; never copy data or secrets between environments.
- Guidance (secondary reading, see ADR-0012): pre-production mirrors the architecture, network topology and deployment process of production; differences are parameters such as endpoint URLs, connection strings and scaling limits; the artifact is built once and the same artifact is deployed everywhere; load tests need production-equivalent environments.
- A QA with fewer cross-account boundaries than PROD would not exercise the PROD communication paths (ADR-0013 rejects it).

## Decision

### 1. Build once, deploy many (Accepted)

The promoted unit is the **same image digest and the same chart version**. The PR from `qa` to `prod` changes the digest and chart version in the PROD values and nothing else. The service code contains no environment switch (no "if prod") and learns its dependencies only through configuration of **logical names** (for example `IDENTITY_GRPC_ENDPOINT`).

### 2. Topology is configuration (Accepted)

Account, endpoint, replica and size differences live in per-environment and per-account files, not in code:

```
deploy/env/qa/<domain>/values.yaml
deploy/env/prod/<domain>/values.yaml
infra/<env>/<domain>/terraform.tfvars   (same Terraform modules in every account)
```

The same modules and charts deploy Layer 1 (one account per environment, domains as namespaces) or Layer 2 (five accounts per environment) by changing variables (ADR-0012). The exact repository layout is a follow-up ticket; the principle is Accepted.

### 3. Parity rule (Accepted)

QA and PROD have the same shape and differ in scale (ADR-0013). QA never has the same resources as PROD. What must not differ: number of accounts and domain boundaries, communication paths, mTLS and certificate mechanisms, Terraform modules, charts, migration tooling, observability wiring and the smoke suite.

### 4. Failure classes and their coverage (Accepted)

| Failure class | Covered by QA? | Coverage |
|---|---|---|
| Code behavior | Yes, same image | Unit, architecture, contract, integration and security tests; contract compatibility checks |
| Wiring: endpoints, certificates, network rules, DNS, permissions | Only if topology matches | Same shape in QA and PROD; startup dependency check; the smoke suite crosses every boundary |
| Scale and capacity | No | Per-replica load test in QA, capacity computed and stated as `TARGET_UNVERIFIED`; never extrapolated (gate 6) |
| Migrations on real volumes | Partially | Expand/contract migrations, rehearsed with a large synthetic dataset |
| Certificate and secret expiry | No | Expiry alarms in every account |
| Disaster recovery | No | Backups plus a drill; `NOT_RUN` until executed |

### 5. How we see that it works (Accepted principles, Proposed numbers)

1. **Configuration schema validation in CI:** every key required by a service must exist for every environment; a missing key fails the pipeline.
2. **Startup dependency check:** a service reports ready only when it reaches its mandatory dependencies.
3. **Synthetic smoke suite**, the same code in QA and PROD, parameterized by base URL and run after every deploy. It exercises every boundary with synthetic data: login, report an incident, publish a budget, run a vote in a test process, receive the notification in the environment's own Telegram bot. Synthetic data makes it safe in PROD (the repository forbids real personal data).
4. **Traces:** OpenTelemetry traces show every account hop (ADR-0008). The urna is excluded: no trace identifiers (AGENTS.md).
5. **Bake window and gate (Proposed numbers):** after deployment, an observation window (proposal: 15 minutes, assumption) with error-rate and latency alarms; on breach the deployment is rolled back automatically to the previous digest with `helm rollback`.
6. **Rolling updates are the default** (blue-green doubles compute and does not fit the 9-EC2 limit; canary needs traffic splitting that the documentation does not define). Readiness gates the rollout.
7. **Expand/contract migrations** so that an old and a new version can run together and a rollback does not need a database rollback.
8. **Expiry alarms** for certificates and secrets.

### 6. Promotion path (Accepted, aligned with AGENTS.md)

`dev` (local compose, ADR-0009) to `qa` to `prod`: the same reviewed commit and image digest; promotion PR with the quality-gate evidence; manual approval (GitHub environments `qa-promotion-approval` reviewer `ldalomoto`, `prod-promotion-approval` reviewer `JuanGuevara90`, per CLAUDE.md); QA must pass the six gates including the smoke suite before the PROD PR; a failed or `NOT_RUN` gate blocks the promotion. The `qa` to `prod` workflow still has to be created (follow-up ticket); it must reference the `prod-promotion-approval` environment.

### 7. Separate n8n and secrets per environment (Accepted)

Each environment has its own n8n (own database, own Telegram bot and token, own webhooks). Secrets are created per environment and never copied. See ADR-0013 section 3.

## Decision status per item

| Item | Status |
|---|---|
| 1 to 4, 6, 7 | Decided by the user (principles), detailed by the architect |
| 5 numbers (bake 15 min) | Proposed assumption |
| Repository layout of `deploy/env` | Pending ticket |

## Options considered

| Option | Verdict |
|---|---|
| A. Different artifact or branch per environment | Rejected: breaks "same digest" and hides drift |
| B. Build once, per-environment configuration, same modules (**selected**) | Selected |
| C. Identical resources in QA and PROD | Rejected: not required by guidance and not affordable; the user was told QA never equals PROD in resources |
| D. QA with fewer accounts than PROD | Rejected: untested boundaries (ADR-0013) |

## Challenge and trade-offs

- A smoke suite in PROD is safe only while all data is synthetic; if real data is ever introduced the suite needs read-only or isolated tenants.
- QA at a smaller scale cannot reveal capacity or contention problems: a QA pass is a precondition, not proof for PROD.
- Rolling updates give no instant traffic switch-back; rollback is a redeploy of the previous digest and relies on expand/contract migrations.
- The 15-minute bake is arbitrary until real traffic and alarm baselines exist.

## Consequences

- `docs/09_DevOps/02_CI_CD_operacion_observabilidad_y_gestion.md` and the operations page (Confluence 10256522) gain the promotion and verification section.
- Follow-up tickets: `qa` to `prod` workflow, per-environment values layout, smoke suite, config-schema check, expiry alarms, a topology-parity test in CI.
- No code or workflow is changed by this ADR.

## Evidence and validation

- Gates for this ADR: smoke suite, schema check, parity test and rollback drill are `NOT_RUN` (not implemented).
