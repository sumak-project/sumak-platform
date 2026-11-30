# SCRUM-120 DEV six-gate run for `38d01b7`

Executed 2026-11-30, about 18:02Z-18:22Z, by an agent under delegated
authority. Synthetic data only. Same method as the
[`56c41c8` run](SCRUM-120-dev-gates-56c41c8.md). Raw output is in
[SCRUM-120-dev-gates-38d01b7/](SCRUM-120-dev-gates-38d01b7/) (tokens removed,
local paths and the n8n host name replaced).

**This record refers only to the frozen SHA below. Merging it creates a newer
`dev` head that has no gate evidence.**

## Decision

**DEV acceptance: GRANTED** by the reviewer `ldalomoto` on 2026-11-30, for
SHA `38d01b7cf0f0e4cf32d80e565597c893b89b57c4` only. All six gates are `PASS`
for the three components. The acceptance includes the new n8n load figures and
the `BLOCKED` subject-link case as a lab baseline. It is not a gate waiver, makes
no capacity claim and approves no QA promotion. The run itself ended
`NOT GRANTED`; the decision below came afterwards.

## Reviewer acceptances

Given by the project owner, reviewer `ldalomoto`, on 2026-11-30 in the project
Telegram chat. The agent that coordinated this run relayed them; the message
numbers, times and texts below were checked against that session's record of the
chat. They were given before this run finished.

| Message | Original text | Accepts | Answering |
| --- | --- | --- | --- |
| 144 (18:04:53Z) | "Acepto a la carga" | The load results as a lab baseline only: no capacity claim, no proof of 5,000 users | Message 143, which quoted the `56c41c8` figures: services p95 at most 204 ms, n8n below 0.7 s, no failures |
| 148 (18:07:12Z) | "Acepto los limites" | (1) Wrong-scope denial not tested because scopes are not enforced for Super Administrator. (2) Live n8n responses are not automatically validated against the OpenAPI contract | Message 145 |

| 165 | "Acepto" | The n8n load figures of this run (p95 755 and 986 ms, maximum 1896 ms, no failures, cause not investigated) and the `BLOCKED` subject-link case | Message 164 |

After message 165, the project owner wrote in the coordinating session's
terminal: "autorizo registrar DEV aceptado para 38d01b7 a nombre de ldalomoto, y
si me llegaron los avisos". This authorizes the record and confirms that the DEV
notifications were received in the Telegram chat.

- These are limit and baseline acceptances, not waivers of any gate.
- Message 144 covered the `56c41c8` figures; the n8n figures of this run and the
  subject-link case are covered by message 165.
- Case states are unchanged: `BLOCKED` and `NOT_RUN` cases did not pass.

## Candidate

| Item | Value |
| --- | --- |
| Source SHA | `38d01b7cf0f0e4cf32d80e565597c893b89b57c4` (tree `e19bbc6212a599f465c03952e4d6f1e970ab57b3`) |
| identity-svc digest (built from `b570d59`) | `sha256:ac754e8dc46db67ae3415c577b4ad43d0e10ea3f7a5c698cb4f461a3a73375a3` |
| config-svc digest (built from `b570d59`) | `sha256:9b3533c5a436af3d097c692411c12bd8e3f43818c9ade2663e419528f9aa43bc` |
| n8n workflow export `sha256sum` | `4d550da34d08d929a157f1bde95b726d1879df8fa4ece2daec69467e0ef89943` |
| n8n nodes and connections (host DEV workflow equals source) | `27a3e8f927a786da553618c7ab94375fd3a9cb9d495bb01e6b620d3fa31df5e1` |
| n8n proxy configuration `default.conf.template` (host equals source) | `89472422d686bf2a5ca848e6025fa8edb62dc500e2b59ebfec2fd4527e9b6749` |
| n8n image | `n8n:2.49.9-sumak1@sha256:60973547f16c7a9b8da9eb89557d73ce1f04209e92b52394b624750d07409c38` |
| PostgreSQL image (n8n host) | `n8n-postgres:16.16-sumak2@sha256:79d98b870bbfb914bc8d6431fddf317708f03a284575f049ed546bb9d463349b` |
| Proxy image (n8n host) | `n8n-nginx:1.31.10-acme-0.4.2-nonroot@sha256:5e180cc180b336cf25e36cbe01ca6cc5d0802bda37125fd49a30cedaaaf8ffeb` |
| DEV | account `632080579751`, `us-east-1`, namespace `sumak-dev` |
| n8n host | account `772355916718`, instance `i-083482e5b7f177dfb` |
| Dataset | synthetic demo users and rules |

## Deployment

**Nothing was redeployed or changed on a host by this run.**
`git diff b570d59 38d01b7` is empty for `services`, `platform`, `contracts`,
`packages`, `build-logic`, `gradle`, the root Gradle files, `deploy`,
`infra/helm`, `infra/images`, `scripts/dev` and `config`, so the images of
identity-svc and config-svc have the same build inputs. Their source label stays
`b570d59`; no image tagged with `38d01b7` was built.

- The runtime change since `56c41c8` is the n8n proxy policy (PR #143), applied
  earlier by the project owner. The host proxy template, DEV workflow and image
  digests match the SHA ([host check](SCRUM-120-dev-gates-38d01b7/n8n-host.log)).
  An unused `Caddyfile` remains on the host.
- 3 of 3 DEV nodes `Ready`; all pods ready with 0 restarts before and after.
  Running image IDs equal the digests, `/health/ready` 200, `nosniff` and CORP
  headers present. Helm revisions: identity 8, config 12.
- `api-gateway` (`sha256:0f7f9307...`) and `bff-admin` (`sha256:e3c7c93f...`)
  were not redeployed. They are not built from the frozen SHA and are outside
  the gate components.
- GitHub deployment workflow: `NOT_RUN` (no in-VPC runner).

## Gate matrix

| Gate | identity-svc | config-svc | n8n |
| --- | --- | --- | --- |
| Unit | PASS | PASS | PASS |
| Architecture | PASS | PASS | PASS (temporary gate, SCRUM-175) |
| Integration | PASS (one case `BLOCKED`, below) | PASS | PASS |
| Contract | PASS | PASS | PASS (accepted limit) |
| Security | PASS (accepted limit) | PASS (accepted limit) | PASS |
| Load/Stress | PASS (within accepted baseline) | PASS (within accepted baseline) | PASS (accepted as lab baseline, message 165) |

## Unit, Architecture, Integration

`./gradlew :services:identity-svc:check :services:config-svc:check --rerun-tasks --no-build-cache --no-daemon`
from a clean clone of the SHA, exit 0,
[log](SCRUM-120-dev-gates-38d01b7/gradle-check.log). Includes
`architectureBoundaryCheck`, Spotless and Testcontainers. Counts from the JUnit
XML results.

| Suite (failures / errors / skipped) | identity-svc | config-svc |
| --- | --- | --- |
| `test` | 472 (0/0/0), 9 of them `HexagonalArchitectureTest` | 211 (0/0/0), 8 of them `HexagonalArchitectureTest` |
| `integrationTest` | 80 (0/0/0) | 70 (0/0/0) |

n8n unit: `python3 -m unittest -v tests.test_n8n_workflow tests.test_n8n_environments tests.test_n8n_dev_secret_script`,
15 tests, exit 0.

n8n Architecture, as defined in
[integration/n8n/README.md](../../integration/n8n/README.md) (temporary, reduced
flow only, to be replaced by SCRUM-176):

| Command | Result |
| --- | --- |
| `python3 -m unittest -v tests.test_n8n_architecture` | 18 tests, exit 0 |
| `python3 -m unittest -v tests.test_n8n_architecture tests.test_n8n_workflow tests.test_n8n_environments` | 32 tests, exit 0 ([log](SCRUM-120-dev-gates-38d01b7/n8n-unit-architecture.log)) |
| `./gradlew :services:config-svc:check :platform:api-gateway:check` (with `--rerun-tasks --no-build-cache --no-daemon`) | exit 0; config-svc 211 and 70, api-gateway 95, no failures or skips ([log](SCRUM-120-dev-gates-38d01b7/n8n-architecture-gradle.log)) |

The limits of that gate (static text checks, no running host inspected, open
egress on TCP 443) are stated in the README and apply.

## Integration (end to end and n8n)

- `python3 scripts/e2e/run_e2e.py --env dev --foreign-env qa --mutate --expired`,
  exit 0: 105 PASS, 0 FAIL, 1 BLOCKED (subject link, no staff directory), 1
  NOT_RUN (wrong scope, not enforced for Super Administrator).
  [Results](SCRUM-120-dev-gates-38d01b7/e2e-dev.json). It changed synthetic DEV
  records (listed in the file) and restored the baseline values. The QA tunnel
  used for the foreign token was already open; QA was only read.
- DEV client path through the ALB and WAF to the gateway, token, GraphQL and
  gRPC services ([script](SCRUM-120-dev-gates-38d01b7/gateway-client.py),
  [log](SCRUM-120-dev-gates-38d01b7/gateway-client.log)): 17 PASS, 0 FAIL,
  read only. From the operator network with the provisional self-signed
  certificate; port 80 gives no connection. Other networks `NOT_RUN`.
- `python3 integration/n8n/tests/e2e_local.py`, exit 0, 40 PASS, 0 FAIL against
  a stub Telegram API ([log](SCRUM-120-dev-gates-38d01b7/n8n-e2e-local.log)).
  DEV signed delivery returned 200 `SENT`; the project owner later confirmed
  that the notifications arrived in the Telegram chat.
- GitHub "Test Suite" on the frozen SHA
  ([run](https://github.com/sumak-project/sumak-platform/actions/runs/46479702145)):
  4 of 4 jobs passed on the first attempt.

## Contract

Matrix check, `generar.py --check`, integrations, traceability, compatibility,
`validar.cjs`, structure review, package tests (3), compiler dependency install
and prerequisite check, official compilers on 7 schema inputs
([evidence](SCRUM-120-dev-gates-38d01b7/compilers.json)) and repository tests
(248): all exit 0 ([log](SCRUM-120-dev-gates-38d01b7/contract.log)).

Accepted limit (message 148): the OpenAPI webhook document compiled and request
rejection cases ran, but no check generated from that document validates the
live n8n responses.

## Security

| Check | Result |
| --- | --- |
| `run_runtime_security_gate.py` ([JSON](SCRUM-120-dev-gates-38d01b7/runtime-security.json), [log](SCRUM-120-dev-gates-38d01b7/runtime-security.log)): local authorization tests, live OIDC, deployed ABAC denial, ZAP baseline on `/health/live` of both services | PASS, 5 of 5; ZAP 0 FAIL, 0 WARN on each service |
| Expired, altered, missing and foreign-environment (QA) token (end-to-end suite) | PASS |
| Secret scan and dependency review: [PR #145 run](https://github.com/sumak-project/sumak-platform/actions/runs/46478403726), same Git tree as the SHA | PASS |
| `trivy image --severity HIGH,CRITICAL` (0.76.2) on both service images and the three n8n host images ([summary](SCRUM-120-dev-gates-38d01b7/image-scan-summary.json)) | PASS, 0 findings. Residual: n8n editor assets still bundle `markdown-it` 13 code that the scanner does not see |
| n8n DEV negatives, HSTS and HTTP redirect ([script](SCRUM-120-dev-gates-38d01b7/n8n-dev-security.py), [log](SCRUM-120-dev-gates-38d01b7/n8n-dev-security.log)) | PASS, 16 of 16 |
| n8n public 404 responses send HSTS, CSP with `base-uri` and `form-action`, and Permissions-Policy ([log](SCRUM-120-dev-gates-38d01b7/n8n-404-headers.log)) | PASS, 5 paths |
| ZAP baseline on the public n8n DEV host ([log](SCRUM-120-dev-gates-38d01b7/n8n-dast.log)) | PASS, exit 0: 67 PASS, 0 FAIL, 0 WARN, 1 INFO (10049, classified INFO in the repository rule file). Rule 10055 is gone |

ZAP image
`zaproxy/zap-stable@sha256:d0fa70b1d435b883ed66ab97f8b50a5406dc75e9fbaeef80a8884293c8f9437c`.

Accepted limit (message 148): wrong-scope denial is `NOT_RUN` for identity and
config because scopes are not enforced for Super Administrator.

## Load/Stress

`PASS` means the workload ran, every check succeeded and the repository harness
defaults held (p95 at most 2000 ms, no error). No approved performance threshold
exists. Acceptance is a separate reviewer decision.

k6 `grafana/k6@sha256:3d8e5c7f1d53ec59408c2ffbd9943602a0985ffcbd4a2430ec00f3ffca89796e`,
[script](SCRUM-120-dev-gates-38d01b7/load/grpc-load.js), all four runs exit 0.
Real gRPC reads authorized with a synthetic token; a request without a token had
to return `UNAUTHENTICATED`. Load: 5 users, 60 s. Stress: ramp to 20 users, 70 s.
Values are `38d01b7` (accepted run `56c41c8`).

| Run | gRPC iterations | approx. calls/s | p50 / p95 / p99 / max ms | Failed checks | Service CPU, memory (one sample) |
| --- | --- | --- | --- | --- | --- |
| Identity load | 912 (914) | 30 (30) | 109 / 128 / 191 / 344 (107 / 137 / 202 / 272) | 0 of 1845 | 80m, 309Mi |
| Config load | 907 (868) | 30 (29) | 109 / 134 / 199 / 309 (110 / 204 / 308 / 312) | 0 of 1835 | 76m, 298Mi |
| Identity stress | 2656 (2683) | 75 (77) | 109 / 140 / 307 / 455 (108 / 141 / 239 / 605) | 0 of 5376 | 79m, 310Mi |
| Config stress | 2684 (2741) | 76 (78) | 108 / 134 / 225 / 856 (105 / 141 / 221 / 503) | 0 of 5433 | 100m, 299Mi |

Services: every p95 is below the accepted 204 ms, with no failure. Some tail
values are higher (identity stress p99, config stress maximum). Summaries (token
removed) and `kubectl top` samples are in
[load/](SCRUM-120-dev-gates-38d01b7/load/). No `ERROR` line in either service log
and 0 restarts. No mutation load. No saturation point was reached or sought.

n8n: `load_webhook.py --requests 100 --concurrency 5`, one `deliveryId`, exit 0
twice (each 96 `SENT`, 4 `IN_PROGRESS`, one send); ten distinct deliveries at
concurrency 2, all `SENT`.

| n8n run | `38d01b7` ms | `56c41c8` ms (accepted) |
| --- | --- | --- |
| Run 1 p50 / p95 / max | 348 / **755** / 1105 | 323 / 694 / 970 |
| Run 2 p50 / p95 / max | 592 / **986** / 1607 | 332 / 675 / 860 |
| Distinct deliveries p50 / max | 752 / 1896 | 716 / 1040 |

No request failed, but both p95 values are above the quoted 0.7 s (run 2 by
about 40%, 46% above the earlier run 2). The reviewer accepted these figures
afterwards (message 165).
All runs made are listed; none was repeated to get a better figure.
[Host samples](SCRUM-120-dev-gates-38d01b7/n8n-host-resources.txt) during run 2:
n8n peak sampled CPU 101 %, memory at most 481 MiB of 1.865 GiB. The cause of the
difference was not investigated.

Limits: one workstation, latency includes the SSM tunnel or public network, one
replica each, one synthetic token, short duration. No capacity claim.

## Open items

| Item | Who acts |
| --- | --- |
| Replace the temporary n8n Architecture gate and the reduced flow (SCRUM-176) | next sprint |
| QA promotion (`NOT_RUN`; no deployment or change in QA or PROD) | gated pull request, separate `ldalomoto` approval |
