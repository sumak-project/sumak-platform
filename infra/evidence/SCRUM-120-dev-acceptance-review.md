# SCRUM-120 DEV acceptance evidence review

Review of 2026-11-30 for Identity, Config and the DEV n8n notification flow
before DEV to QA. Compiled from tracked records, GitHub and Jira. Limits and
owners: [SCRUM-119 register](SCRUM-119-sprint-1-limits-and-blockers.md).

Later run: [six gates for `6e9ccac`](SCRUM-120-dev-gates-6e9ccac.md)
(acceptance still not granted).

## Decision

**DEV acceptance: NOT GRANTED.** No candidate has all six gates `PASS` for one
source SHA and digest set across Identity, Config and the DEV n8n flow, with no
open failure. This follows from the ticket criteria (missing, failed, skipped or
`NOT_RUN` blocks a positive decision). It is not a reviewer approval, and no
waiver is created here. A `Done` ticket is not counted as a `PASS`.

The QA promotion of `f2e48e1` on 2026-11-29 was approved by `ldalomoto`
([run](https://github.com/sumak-project/sumak-platform/actions/runs/46297484592),
[SCRUM-162](SCRUM-162-qa-deploy.md)). That history is not changed by this
review.

## Candidates

| Candidate | Source | Identity digest | Config digest |
| --- | --- | --- | --- |
| A: last complete six-gate record | `f2e48e184d59eba6a1073421d363128754202523` | `sha256:235cddb52b859a7a4978a5675f7629675c7d7b96ac76dfe630373e03f6621408` | `sha256:b2076a736a003f46b0e1a555b24a3825586d51fe8b6fc310fb49e0043e1f898e` |
| B: running in DEV | Identity `e48a2fb4f41c2475ca321ff60bbc5f052181845e`; Config `f2e48e1` | `sha256:79bef5729e62eabfba4c1d59a3b26a3237ad03e2455a2e20ee3e9655e320d91c` | same as A |

`dev` was at `f4ba9ad` before the review records. Config source changed after
`f2e48e1` (latest `e805834`) and that source is not the running Config image.
Each new `dev` commit, including these records, invalidates exact-SHA evidence
for the new head.

## Candidate A: Identity and Config

Dataset `synthetic-dev-health-v1`; schemas Identity v3, Config v2. Commands and
results: [promotion record](SCRUM-148-dev-promotion-evidence-f2e48e184d59eba6a1073421d363128754202523.json).
On 2026-11-30, `validate_promotion.py --defer-manual-approval <record>` passed;
without that option it blocks because the record says `NOT_APPROVED`.

| Gate | Identity | Config | Command | Versions | Exit | Negative cases | Link |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Unit | PASS | PASS | `./gradlew :services:identity-svc:test :services:identity-svc:architectureBoundaryCheck :services:config-svc:test -x spotlessJava` | Tool versions not recorded | Not recorded; log `BUILD SUCCESSFUL` | Not itemized | [log](SCRUM-148-dev-unit-architecture-f2e48e184d59eba6a1073421d363128754202523.log) |
| Architecture | PASS | PASS (tests inside `test`; no separate task recorded) | Same command | Not recorded | Not recorded | Not itemized | Same log |
| Integration | PASS | PASS | `./gradlew :services:<service>:integrationTest` | `postgres:16-alpine`, `apache/kafka:4.1.1` | 0 | Not itemized | [JSON](SCRUM-148-dev-integration-f2e48e184d59eba6a1073421d363128754202523.json) |
| Contract | PASS | PASS | `run_official_contract_compilers.py` and deterministic checks | graphql 16.15.0, buf 1.75.0, others in the JSON | 0 | Not itemized | [JSON](SCRUM-148-dev-contract-compilers-f2e48e184d59eba6a1073421d363128754202523.json), [log](SCRUM-148-dev-contract-validation-f2e48e184d59eba6a1073421d363128754202523.log) |
| Security | PASS, later contradicted | PASS, later contradicted | `run_runtime_security_gate.py` | Tool versions not itemized | 0 | Altered signature rejected; ABAC denial | [JSON](SCRUM-148-dev-runtime-security-f2e48e184d59eba6a1073421d363128754202523.json) |
| Load/Stress | NOT_RUN (no Identity request) | PASS, readiness endpoint only; stress NOT_RUN | `run_load_stress_gate.py`, 5 users, 30 s | `grafana/k6:latest` (unpinned) | 0 | None | [JSON](SCRUM-148-dev-load-f2e48e184d59eba6a1073421d363128754202523.json), [workload](SCRUM-148-dev-load-f2e48e184d59eba6a1073421d363128754202523.js) |

The record marks the load gate `PASS` as a whole; this review narrows it to
what the workload called. Later end-to-end runs on these digests in DEV and QA
**FAILED** 2 foreign-token cases ([SCRUM-76](SCRUM-76-e2e-suite.md)). The fix is
only in candidate B.

## Candidate B: Identity and Config

CI runs used the pull request head, whose Git tree equals the squash commit.
Command: `./gradlew <service tasks> --no-daemon`. A successful job means exit 0.

| Gate | Identity `e48a2fb` | Config `e805834` source (not deployed) |
| --- | --- | --- |
| Unit | PASS, [PR #127 run](https://github.com/sumak-project/sumak-platform/actions/runs/46387248564) (`:services:identity-svc:check`) | PASS, [PR #113 run](https://github.com/sumak-project/sumak-platform/actions/runs/46379773404) (`:services:config-svc:check`) |
| Architecture | PASS, same run | PASS, same run |
| Integration | PASS, same run | PASS, same run |
| Contract | NOT_RUN (steps skipped) | NOT_RUN (steps skipped); compilers ran earlier at `da23763` in [PR #121](https://github.com/sumak-project/sumak-platform/actions/runs/46378048087) |
| Security | NOT_RUN as a gate. Partial: [secret, dependency and permission scans](https://github.com/sumak-project/sumak-platform/actions/runs/46387248537) PASS; foreign-token rejection PASS in DEV; DAST NOT_RUN | NOT_RUN |
| Load/Stress | NOT_RUN | NOT_RUN |

End-to-end on the running DEV digests (suite `e48a2fb`, dataset synthetic demo
users): `python3 scripts/e2e/run_e2e.py --env dev --foreign-env qa --mutate
--expired`, exit 0, 105 PASS, 0 FAIL, 1 BLOCKED (subject link, no staff
directory), 1 NOT_RUN (wrong scope). Negative cases include foreign and expired
tokens. [Record](SCRUM-170-dev-verification.md),
[results](SCRUM-170-e2e-dev-e48a2fb.json). QA: NOT_RUN.

## DEV n8n notification flow

Scope: the reduced signed-webhook flow. Excluded as deferred: SCRUM-109,
opt-out and outcome callbacks. No record binds the six gates to one workflow
export digest and source SHA.

| Gate | Status | Available partial evidence and negative cases |
| --- | --- | --- |
| Unit | NOT_RUN as a bound gate | `python3 -m unittest tests.test_n8n_workflow tests.test_n8n_environments tests.test_n8n_dev_secret_script` at `bf64da4`, 2026-11-30: 11 tests OK, exit 0 |
| Architecture | NOT_RUN | No architecture check recorded |
| Integration | NOT_RUN as a bound gate | Local stub run 35 PASS (stale time, reused nonce, malformed and duplicate requests); DEV delivery `SENT`; n8n stopped recorded `UNKNOWN` ([SCRUM-112](https://sumak-project.atlassian.net/browse/SCRUM-112), [record](../../integration/n8n/DEPLOY_DEV.md)) |
| Contract | NOT_RUN as a bound gate | Request and response rules in the [README](../../integration/n8n/README.md) |
| Security | NOT_RUN as a bound gate | DEV unsigned and wrong-key requests 401; public editor 404; DAST NOT_RUN |
| Load/Stress | NOT_RUN as a bound gate | 100 requests, concurrency 5, one `deliveryId`; no distinct-delivery load ([record](../../integration/n8n/DEPLOY_DEV.md)) |

Full-flow items not run are future work: notification service, consent and
opt-out, outcome callbacks, dead-letter queue, field ingestion.

## Related tickets (Jira state on 2026-11-30, not gate results)

| Group | Done | Not Done |
| --- | --- | --- |
| Identity | SCRUM-65, 72, 73, 74, 75, 77, 170 | SCRUM-76 |
| Config | SCRUM-90, 91, 93, 149 | SCRUM-92, 94, 95 (In Review) |
| n8n | SCRUM-106, 107, 108, 110, 111, 112, 113, 114, 150, 151 | SCRUM-169 (In Progress) |
| Aggregate | SCRUM-143, 144, 145, 146, 148 | SCRUM-147; SCRUM-162 (In Progress) |

SCRUM-75 records numeric load as `NOT_RUN`
([record](SCRUM-75-identity-concurrent-revocation.md)); SCRUM-91 does the same
([record](SCRUM-91-config-concurrent-publication.md)).

## Promotion and isolation

| Check | Status |
| --- | --- |
| Candidate A digests equal in DEV and QA on 2026-11-29 | PASS ([SCRUM-121](SCRUM-121-qa-health-rollback.md)) |
| Candidate B digests moved to QA | NOT_RUN; Identity differs between DEV and QA by record |
| Credentials, data and network isolation | PARTIAL; RAM and access entries BLOCKED; acceptance PENDING ([SCRUM-126](SCRUM-126-qa-dev-isolation.md)) |

## Blockers to a positive decision

| Blocker | Who acts |
| --- | --- |
| Freeze one source SHA; publish both digests; deploy to DEV (lab session and credentials required) | `ldalomoto` |
| Rerun all six gates for that SHA, with exit status, versions and negative cases for each service, including Identity load | `ldalomoto` (delivery), SCRUM-147 and SCRUM-162 |
| Define and record the n8n gates for that SHA, or obtain `WAIVED_WITH_ADR` for each inapplicable or unrun gate | `ldalomoto` as reviewer |
| Review isolation record and pending waivers | `ldalomoto` |
| Promote the accepted digests to QA through the gated pull request | `ldalomoto` approval; SCRUM-159 |
