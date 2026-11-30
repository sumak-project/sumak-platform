# SCRUM-120 DEV six-gate run for `56c41c8`

Executed 2026-11-30, about 16:00Z-16:25Z, by an agent under delegated
authority. Synthetic data only. Same method as the
[`b570d59` run](SCRUM-120-dev-gates-b570d59.md). Raw output is in
[SCRUM-120-dev-gates-56c41c8/](SCRUM-120-dev-gates-56c41c8/) (tokens removed,
local paths and the n8n host name replaced).

**This record refers only to the frozen SHA below. Merging it creates a newer
`dev` head that has no gate evidence.**

## Decision

**DEV acceptance: NOT GRANTED.** n8n Security is `FAIL` (one ZAP warning) and
n8n Architecture is `NOT_RUN`. The load measurements and the n8n contract limit
are not accepted. No waiver or reviewer acceptance exists; only `ldalomoto` may
record one.

## Candidate

| Item | Value |
| --- | --- |
| Source SHA | `56c41c8498208906902ecb7f1397944ee2fcfba5` (tree `5650632896796cc5577e7e1d5cce9cf5ecb0ca6b`) |
| identity-svc digest (built from `b570d59`) | `sha256:ac754e8dc46db67ae3415c577b4ad43d0e10ea3f7a5c698cb4f461a3a73375a3` |
| config-svc digest (built from `b570d59`) | `sha256:9b3533c5a436af3d097c692411c12bd8e3f43818c9ade2663e419528f9aa43bc` |
| n8n workflow export `sha256sum` | `4d550da34d08d929a157f1bde95b726d1879df8fa4ece2daec69467e0ef89943` |
| n8n nodes and connections (host DEV workflow equals source) | `27a3e8f927a786da553618c7ab94375fd3a9cb9d495bb01e6b620d3fa31df5e1` |
| n8n proxy configuration `default.conf.template` | `dac90800428799e5452d1419021591f85334d782b8106115000b83d5bc3c2247` |
| n8n image | `n8n:2.49.9-sumak1@sha256:60973547f16c7a9b8da9eb89557d73ce1f04209e92b52394b624750d07409c38` |
| PostgreSQL image (n8n host) | `n8n-postgres:16.16-sumak2@sha256:79d98b870bbfb914bc8d6431fddf317708f03a284575f049ed546bb9d463349b` |
| Proxy image (n8n host) | `n8n-nginx:1.31.10-acme-0.4.2-nonroot@sha256:5e180cc180b336cf25e36cbe01ca6cc5d0802bda37125fd49a30cedaaaf8ffeb` |
| DEV | account `632080579751`, `us-east-1`, namespace `sumak-dev` |
| n8n host | account `772355916718`, instance `i-083482e5b7f177dfb` |
| Dataset | synthetic demo users and rules |

## Deployment

**Nothing was redeployed.** `git diff b570d59 56c41c8` is empty for `services`,
`platform`, `contracts`, `packages`, `build-logic`, `gradle`, the root Gradle
files and `deploy`, so the images of identity-svc and config-svc have the same
build inputs. Their source label stays `b570d59`; no image tagged with
`56c41c8` exists.

- The only runtime change since `b570d59` for the gate components is the n8n
  proxy configuration (PR #139), applied earlier by the project owner. The host
  deployment files and DEV workflow match the SHA and the three containers run
  the pinned digests ([host check](SCRUM-120-dev-gates-56c41c8/n8n-host.log)).
  An unused `Caddyfile` remains on the host. The `qa/alb` change belongs to
  QA and was applied under SCRUM-174.
- The lab nodes had been restarted: 3 of 3 DEV nodes `Ready`; all pods ready
  with 0 restarts before and after the run. Running image IDs equal the digests,
  `/health/ready` 200, `nosniff` and CORP headers present. Helm revisions:
  identity 8, config 12.
- `api-gateway` (`sha256:0f7f9307...`) and `bff-admin` (`sha256:e3c7c93f...`)
  were not redeployed (`platform` unchanged since `b570d59`). They are not built
  from the frozen SHA and are outside the gate components.
- GitHub deployment workflow: `NOT_RUN` (no in-VPC runner).

## Gate matrix

| Gate | identity-svc | config-svc | n8n |
| --- | --- | --- | --- |
| Unit | PASS | PASS | PASS |
| Architecture | PASS | PASS | NOT_RUN |
| Integration | PASS | PASS | PASS |
| Contract | PASS | PASS | PASS (limit below) |
| Security | PASS (limit below) | PASS (limit below) | **FAIL** |
| Load/Stress | PASS (measured, not accepted) | PASS (measured, not accepted) | PASS (measured, not accepted) |

## Unit, Architecture, Integration

`./gradlew :services:identity-svc:check :services:config-svc:check --rerun-tasks --no-build-cache --no-daemon`
from a clean clone of the SHA, exit 0,
[log](SCRUM-120-dev-gates-56c41c8/gradle-check.log). Includes
`architectureBoundaryCheck`, Spotless and Testcontainers. Counts from the JUnit
XML results.

| Suite (failures / errors / skipped) | identity-svc | config-svc |
| --- | --- | --- |
| `test` | 472 (0/0/0), 9 of them `HexagonalArchitectureTest` | 211 (0/0/0), 8 of them `HexagonalArchitectureTest` |
| `integrationTest` | 80 (0/0/0) | 70 (0/0/0) |

n8n unit: `python3 -m unittest -v tests.test_n8n_workflow tests.test_n8n_environments tests.test_n8n_dev_secret_script`,
15 tests, exit 0. n8n Architecture: no architecture check is defined.

## Integration (end to end and n8n)

- `python3 scripts/e2e/run_e2e.py --env dev --foreign-env qa --mutate --expired`,
  exit 0: 105 PASS, 0 FAIL, 1 BLOCKED (subject link, no staff directory), 1
  NOT_RUN (wrong scope, not enforced for Super Administrator).
  [Results](SCRUM-120-dev-gates-56c41c8/e2e-dev.json). It changed synthetic DEV
  records (listed in the file) and restored the baseline values.
- DEV client path through the ALB and WAF to the gateway, token, GraphQL and
  gRPC services ([script](SCRUM-120-dev-gates-56c41c8/gateway-client.py),
  [log](SCRUM-120-dev-gates-56c41c8/gateway-client.log)): 17 PASS, 0 FAIL,
  read only. From the operator network with the provisional self-signed
  certificate; port 80 gives no connection. Other networks `NOT_RUN`.
- `python3 integration/n8n/tests/e2e_local.py`, exit 0, 40 PASS, 0 FAIL against
  a stub Telegram API ([log](SCRUM-120-dev-gates-56c41c8/n8n-e2e-local.log)).
  DEV signed delivery returned 200 `SENT`; receipt in the Telegram chat was not
  checked by a person.
- GitHub "Test Suite" on the frozen SHA
  ([run](https://github.com/sumak-project/sumak-platform/actions/runs/46457303194)):
  attempt 1 `FAIL` in the end-to-end job while building the ephemeral Keycloak
  image (checksum mismatch on a library downloaded from Maven Central); the
  other three jobs passed. A rerun of the failed job, without changes, passed
  (4 of 4). The cause of the mismatch was not investigated further.

## Contract

Matrix check, `generar.py --check`, integrations, traceability, compatibility,
`validar.cjs`, structure review, package tests (3), official compilers on 7
schema inputs ([evidence](SCRUM-120-dev-gates-56c41c8/compilers.json)) and
repository tests (230) exit 0
([log](SCRUM-120-dev-gates-56c41c8/contract.log)). The log also keeps the first
attempt, made before the compiler dependencies were installed in the right
directory: `npm ci` and the compiler run exited 1, and the repository tests
skipped 1 of 222. All were rerun after `npm ci` in
`contracts/executable/validacion`.

Limit for n8n: the OpenAPI webhook document compiled and request rejection cases
ran, but no check generated from that document validates the live responses.

## Security

| Check | Result |
| --- | --- |
| `run_runtime_security_gate.py` ([JSON](SCRUM-120-dev-gates-56c41c8/runtime-security.json), [log](SCRUM-120-dev-gates-56c41c8/runtime-security.log)): local authorization tests, live OIDC, deployed ABAC denial, ZAP baseline on `/health/live` of both services | PASS, 5 of 5; ZAP 0 FAIL, 0 WARN on each service |
| Expired, altered, missing and foreign-environment (QA) token (end-to-end suite) | PASS |
| Secret scan and dependency review: [PR #141 run](https://github.com/sumak-project/sumak-platform/actions/runs/46455844099), same Git tree as the SHA | PASS; no changed Gradle inputs for the dependency delta |
| `trivy image --severity HIGH,CRITICAL` (0.76.2) on both service images and the three n8n host images ([summary](SCRUM-120-dev-gates-56c41c8/image-scan-summary.json)) | PASS, 0 findings. Residual: n8n editor assets still bundle `markdown-it` 13 code that the scanner does not see |
| n8n DEV negatives, HSTS and HTTP redirect ([log](SCRUM-120-dev-gates-56c41c8/n8n-dev-security.log)) | PASS, 16 of 16 |
| n8n public 404 responses send HSTS, CSP and Permissions-Policy ([log](SCRUM-120-dev-gates-56c41c8/n8n-404-headers.log)) | PASS, 5 paths |
| ZAP baseline on the public n8n DEV host ([log](SCRUM-120-dev-gates-56c41c8/n8n-dast.log)) | **FAIL**, exit 2: 66 PASS, 0 FAIL, 1 WARN, rule 10055 on 3 URLs |

Limit for identity and config: wrong-scope denial is `NOT_RUN` because scopes are
not enforced for Super Administrator; the reviewer decides whether that is
acceptable.

The n8n warning: the policy `default-src 'none'; frame-ancestors 'none'` does not
define `form-action` and `base-uri`, which do not fall back to `default-src`. The
10038 and 10063 findings of the `b570d59` run are gone. Unlisted ZAP warnings
block; no code, rule file or waiver was changed. ZAP image
`zaproxy/zap-stable@sha256:d0fa70b1d435b883ed66ab97f8b50a5406dc75e9fbaeef80a8884293c8f9437c`.

## Load/Stress

`PASS` means the workload ran, every check succeeded and the repository harness
defaults held (p95 at most 2000 ms, no error). No approved performance threshold
exists; acceptance is open.

k6 `grafana/k6@sha256:3d8e5c7f1d53ec59408c2ffbd9943602a0985ffcbd4a2430ec00f3ffca89796e`,
[script](SCRUM-120-dev-gates-56c41c8/load/grpc-load.js), all four runs exit 0.
Real gRPC reads authorized with a synthetic token; a request without a token had
to return `UNAUTHENTICATED`. Load: 5 users, 60 s. Stress: ramp to 20 users, 70 s.

| Run | gRPC iterations | approx. calls/s | p50 / p95 / p99 / max ms | Failed checks | Service CPU, memory (one sample) |
| --- | --- | --- | --- | --- | --- |
| Identity load | 914 | 30 | 107 / 137 / 202 / 272 | 0 of 1849 | 232m, 291Mi |
| Config load | 868 | 29 | 110 / 204 / 308 / 312 | 0 of 1757 | 200m, 283Mi |
| Identity stress | 2683 | 77 | 108 / 141 / 239 / 605 | 0 of 5431 | 143m, 296Mi |
| Config stress | 2741 | 78 | 105 / 141 / 221 / 503 | 0 of 5548 | 177m, 286Mi |

Summaries (token removed) and `kubectl top` samples are in
[load/](SCRUM-120-dev-gates-56c41c8/load/). No `ERROR` line in either service log
and 0 restarts. No mutation load. No saturation point was reached or sought.

n8n: `load_webhook.py --requests 100 --concurrency 5`, one `deliveryId`, exit 0
twice: p50/p95/max 323/694/970 ms and 332/675/860 ms (96 `SENT`, 4
`IN_PROGRESS`, one send each). Ten distinct deliveries at concurrency 2: all
`SENT`, p50 716 ms, max 1040 ms.
[Host samples](SCRUM-120-dev-gates-56c41c8/n8n-host-resources.txt) during the
second run: n8n peak sampled CPU 108 %, memory at most 644 MiB of 1.865 GiB.

Limits: one workstation, latency includes the SSM tunnel or public network, one
replica each, one synthetic token, short duration. No capacity claim.

## Open items

| Item | Who acts |
| --- | --- |
| n8n nginx: add `form-action 'none'; base-uri 'none'` to the policy (new SHA, host update, rerun), or record `WAIVED_WITH_ADR` or a reviewed rule classification | `ldalomoto` decides; delivery fixes; host update by the project owner |
| n8n Architecture gate: define it or waive | `ldalomoto` |
| Review load measurements, wrong-scope limit and n8n contract limit; DEV acceptance | `ldalomoto` |
| QA promotion of an accepted candidate (`NOT_RUN`; no deployment or change in QA by this run, which only read a QA demo token) | gated pull request, `ldalomoto` approval |
