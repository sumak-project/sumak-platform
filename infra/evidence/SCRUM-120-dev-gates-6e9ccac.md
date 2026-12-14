# SCRUM-120 DEV six-gate run for `6e9ccac`

Executed 2026-11-30, about 10:15Z-10:40Z, by an agent under delegated authority.
Synthetic data only. Follows the
[acceptance review](SCRUM-120-dev-acceptance-review.md). Raw output is in
[SCRUM-120-dev-gates-6e9ccac/](SCRUM-120-dev-gates-6e9ccac/) (tokens removed,
local paths and the n8n host name replaced).

**This record refers only to the frozen SHA below. Merging it creates a newer
`dev` head that has no gate evidence.**

## Decision

**DEV acceptance: NOT GRANTED.** The Security gate is `FAIL` for Identity,
Config and n8n, and n8n Architecture is `NOT_RUN`. No waiver or reviewer
acceptance exists; only `ldalomoto` may record one.

## Candidate

| Item | Value |
| --- | --- |
| Source SHA | `6e9ccacf1e2f081b8a986bd075b0082f00e17112` |
| identity-svc digest | `sha256:b4acd6b2bd8913b1c23acf1e084685128184c9b6ae2b20b8f893606e2a59e6a5` |
| config-svc digest | `sha256:e7ae0cbd996f7f1517261b3389baefdb96b573a7fbaecf04034d3956068f4a3c` |
| n8n workflow export `sha256sum` | `4d550da34d08d929a157f1bde95b726d1879df8fa4ece2daec69467e0ef89943` |
| n8n published nodes and connections hash (live equals export) | `63204bcc6421bc1e452525193e2cc55c25ecd1ca22bb5e789b4e3b8c3b4b9024` |
| n8n image | `docker.n8n.io/n8nio/n8n:2.49.8@sha256:9a83f64039070a846723cdf7d95b85db9ad1e6fadb38cad1ca12eceb04e04f33` |
| DEV | account `632080579751`, `us-east-1`, namespace `sumak-dev`; Identity schema 3, Config schema 2 |
| n8n host | account `772355916718`, instance `i-083482e5b7f177dfb` |
| Dataset | synthetic demo users and rules |

## Publication and deployment

- Images built and pushed by the manual workflow, Trivy 0.70.0 HIGH/CRITICAL
  gate passed: [identity](https://github.com/sumak-project/sumak-platform/actions/runs/46398356497),
  [config](https://github.com/sumak-project/sumak-platform/actions/runs/46398362066).
- Deployed from an operator workstation through the SSM tunnel with
  `scripts/dev/deploy_dev_service.sh` from a clean clone of the SHA. Helm:
  identity revision 6 -> 7, config 10 -> 11. Migration Jobs completed with no
  schema change. Running pod image IDs equal the digests, 0 restarts,
  `/health/ready` 200 before and after the gates. Rollback `NOT_RUN`.
- The webhook sender stayed enabled. The n8n host was not changed: its five
  deployment files match the SHA byte for byte
  ([host check](SCRUM-120-dev-gates-6e9ccac/n8n-host.log)).
- GitHub deployment workflow: `NOT_RUN` (no in-VPC runner).

## Gate matrix

| Gate | identity-svc | config-svc | n8n |
| --- | --- | --- | --- |
| Unit | PASS | PASS | PASS |
| Architecture | PASS | PASS | NOT_RUN |
| Integration | PASS | PASS | PASS |
| Contract | PASS | PASS | PASS (limit below) |
| Security | **FAIL** | **FAIL** | **FAIL** |
| Load/Stress | PASS (measured) | PASS (measured) | PASS (measured) |

Tools: Java 21.0.13.1, Gradle 8.14.3, Python 3.13.5, Node 22.23.5, Docker
29.10.1, Helm 4.3.0.

## Unit, Architecture, Integration

`./gradlew :services:identity-svc:check :services:config-svc:check --rerun-tasks --no-build-cache --no-daemon`,
exit 0, [log](SCRUM-120-dev-gates-6e9ccac/gradle-check.log). Includes
`architectureBoundaryCheck`, Spotless (not excluded) and Testcontainers
(`postgres:16-alpine`, `apache/kafka:4.1.1`). Test counts come from the JUnit
XML results.

| Suite | identity-svc | config-svc |
| --- | --- | --- |
| `test` (failures / errors / skipped) | 472 (0/0/0), 9 of them `HexagonalArchitectureTest` | 211 (0/0/0), 8 of them `HexagonalArchitectureTest` |
| `integrationTest` | 80 (0/0/0) | 70 (0/0/0) |

Negative cases include authorization and token denials, optimistic concurrency,
idempotency conflicts, database role isolation and outbox failures. A first
attempt exited 1 because the temporary filesystem was full; the run above is a
complete rerun on disk.

n8n unit: `python3 -m unittest -v tests.test_n8n_workflow tests.test_n8n_environments tests.test_n8n_dev_secret_script`,
11 tests, exit 0. n8n Architecture: no architecture check is defined.

## Integration (end to end and n8n)

- `python3 scripts/e2e/run_e2e.py --env dev --mutate --expired`, exit 0: 101
  PASS, 0 FAIL, 1 BLOCKED (subject link, no staff directory), 2 NOT_RUN
  (wrong scope; foreign-environment token).
  [Results](SCRUM-120-dev-gates-6e9ccac/e2e-dev.json). It changed synthetic DEV
  records (listed in the file) and restored the baseline values.
- `python3 integration/n8n/tests/e2e_local.py`, exit 0, 40 PASS, 0 FAIL against
  a stub Telegram API, with rejection, replay, conflict, provider failure, rate
  limit and restart cases ([log](SCRUM-120-dev-gates-6e9ccac/n8n-e2e-local.log)).
  DEV signed delivery returned 200 `SENT`.

## Contract

All commands exit 0 ([log](SCRUM-120-dev-gates-6e9ccac/contract.log)):
catalogue matrix check, `generar.py --check`, integrations, traceability,
compatibility, `validar.cjs`, structure review, package tests (3), repository
tests (225), and the official compilers on 7 schema inputs
([evidence](SCRUM-120-dev-gates-6e9ccac/compilers.json): graphql 16.15.0, buf
1.75.0, AsyncAPI parser 3.6.6, OpenAPI parser 10.0.0).

Limit for n8n: the OpenAPI webhook document compiled and request rejection cases
ran, but no check generated from that document validates the live responses.

## Security: FAIL

| Check | Result |
| --- | --- |
| `run_runtime_security_gate.py` ([JSON](SCRUM-120-dev-gates-6e9ccac/runtime-security.json), [log](SCRUM-120-dev-gates-6e9ccac/runtime-security.log)) | **FAIL**, exit 1 |
| Local Identity and Config authorization tests; live OIDC (altered signature rejected); deployed ABAC denial | PASS |
| ZAP baseline on `/health/live` of both services | **FAIL**, exit 2 each: X-Content-Type-Options missing (10021) and Cross-Origin-Resource-Policy missing (90004) |
| Expired, altered and missing token (end-to-end suite) | PASS |
| Secret and dependency scanning: [PR #130 run](https://github.com/sumak-project/sumak-platform/actions/runs/46396714333), same Git tree `c02505ae` as the SHA | PASS; dependency delta step had no changed inputs. Image scan at publication PASS |
| Foreign-environment (QA) token rejection | NOT_RUN: the agent's permission policy denied opening the QA tunnel |
| n8n DEV negatives: wrong credential and key, stale, extra field, unknown destination, unsigned, editor and PROD path not public, replay, conflict ([log](SCRUM-120-dev-gates-6e9ccac/n8n-dev-security.log)) | PASS, 15 of 15 |
| ZAP baseline on the public n8n DEV host ([log](SCRUM-120-dev-gates-6e9ccac/n8n-dast.log)) | **FAIL**, exit 2: Strict-Transport-Security missing (10035); only 404 pages were crawled |
| `trivy image --severity HIGH,CRITICAL` (0.76.2) on the pinned n8n host images ([summary](SCRUM-120-dev-gates-6e9ccac/n8n-image-scan-summary.json)) | **FAIL**: n8n 13 HIGH; PostgreSQL 103 HIGH, 7 CRITICAL; Caddy 91 HIGH, 7 CRITICAL |

ZAP image `zaproxy/zap-stable@sha256:d0fa70b1d435b883ed66ab97f8b50a5406dc75e9fbaeef80a8884293c8f9437c`.
The earlier `f2e48e1` DAST record lists only the base URL and `robots.txt`; this
run started at `/health/live`, which returns 200, and so exercised the headers of
successful responses. The earlier `PASS` does not cover them.

## Load/Stress

`PASS` means the workload ran, every check succeeded and the repository harness
defaults held (p95 at most 2000 ms, no error). No approved performance threshold
exists for this scope; the reviewer decides whether these measurements suffice.

k6 2.4.0
(`grafana/k6@sha256:3d8e5c7f1d53ec59408c2ffbd9943602a0985ffcbd4a2430ec00f3ffca89796e`),
[script](SCRUM-120-dev-gates-6e9ccac/load/grpc-load.js), run as
`k6 run --summary-export ... grpc-load.js` with `SERVICE` and `PROFILE`; all
four runs exit 0. Real gRPC reads: Identity `MyAdminIdentity` and
`InstitutionalUsers`; Config `AgeThresholds` and `Configuration` (each
authorized through Identity). A request without a token had to return
`UNAUTHENTICATED`. Load: 5 users, 60 s. Stress: ramp to 20 users, 70 s.

| Run | gRPC iterations | approx. calls/s | p50 / p95 / p99 / max ms | Failed checks | Service CPU, memory (one sample) |
| --- | --- | --- | --- | --- | --- |
| Identity load | 983 | 33 | 99 / 111 / 125 / 263 | 0 of 1987 | 313m, 288Mi |
| Config load | 967 | 32 | 101 / 116 / 131 / 230 | 0 of 1955 | 230m, 277Mi |
| Identity stress | 2895 | 82 | 99 / 129 / 174 / 400 | 0 of 5858 | 247m, 292Mi |
| Config stress | 2523 | 72 | 100 / 171 / 467 / 2378 | 0 of 5106 | 243m, 281Mi |

Summaries and `kubectl top` samples are in
[load/](SCRUM-120-dev-gates-6e9ccac/load/). No error line in either service log
and 0 restarts. No mutation load. No saturation point was reached or sought.

n8n: `load_webhook.py --requests 100 --concurrency 5`, one `deliveryId`, exit 0
twice: p50/p95/max 319/661/875 ms (93 `SENT`, 7 `IN_PROGRESS`) and 304/734/971
ms (96, 4); one send each. Ten distinct deliveries at concurrency 2: all `SENT`,
p50 715 ms, max 831 ms. [Host samples](SCRUM-120-dev-gates-6e9ccac/n8n-host-resources.txt)
during the second run: n8n peak sampled CPU 121 %, memory under 500 MiB of
1.865 GiB.

Limits: one workstation, latency includes the SSM tunnel or public network, one
replica each, one synthetic token, short duration. Config stress overlapped the
first n8n load. No capacity claim.

## Open items

| Item | Who acts |
| --- | --- |
| Add the two response headers to Identity and Config (new SHA, rerun all gates), or record `WAIVED_WITH_ADR` | `ldalomoto` decides; delivery fixes |
| n8n: HSTS header, update or accept vulnerable host images, or waive | `ldalomoto` |
| n8n Architecture gate: define it or waive | `ldalomoto` |
| Foreign-environment token case: permit the QA read or run it manually | `ldalomoto` |
| Review load measurements and the n8n contract limit; DEV acceptance | `ldalomoto` |
| QA promotion of an accepted candidate (`NOT_RUN`; nothing changed in QA or PROD) | gated pull request, `ldalomoto` approval |
