# SCRUM-120 DEV six-gate run for `b570d59`

Executed 2026-11-30, about 14:17Z-14:45Z, by an agent under delegated authority.
Synthetic data only. Same method as the
[`6e9ccac` run](SCRUM-120-dev-gates-6e9ccac.md). Raw output is in
[SCRUM-120-dev-gates-b570d59/](SCRUM-120-dev-gates-b570d59/) (tokens removed,
local paths and the n8n host name replaced).

**This record refers only to the frozen SHA below. Merging it creates a newer
`dev` head that has no gate evidence.**

## Decision

**DEV acceptance: NOT GRANTED.** n8n Security is `FAIL`, n8n Architecture is
`NOT_RUN`, and Identity and Config Security stay `NOT_RUN` because the
foreign-environment token case did not run. No waiver or reviewer acceptance
exists; only `ldalomoto` may record one.

## Candidate

| Item | Value |
| --- | --- |
| Source SHA | `b570d59f2b3f01c3e842f0613517cf731b2081e9` (tree `9a28afa41370f341bcc2dc9eb5fdec44aebe5766`) |
| identity-svc digest | `sha256:ac754e8dc46db67ae3415c577b4ad43d0e10ea3f7a5c698cb4f461a3a73375a3` |
| config-svc digest | `sha256:9b3533c5a436af3d097c692411c12bd8e3f43818c9ade2663e419528f9aa43bc` |
| n8n workflow export `sha256sum` | `4d550da34d08d929a157f1bde95b726d1879df8fa4ece2daec69467e0ef89943` |
| n8n nodes and connections (host export equals source) | `27a3e8f927a786da553618c7ab94375fd3a9cb9d495bb01e6b620d3fa31df5e1` |
| n8n image | `n8n:2.49.9-sumak1@sha256:60973547f16c7a9b8da9eb89557d73ce1f04209e92b52394b624750d07409c38` |
| PostgreSQL image (n8n host) | `n8n-postgres:16.16-sumak2@sha256:79d98b870bbfb914bc8d6431fddf317708f03a284575f049ed546bb9d463349b` |
| Proxy image (n8n host) | `n8n-nginx:1.31.10-acme-0.4.2-nonroot@sha256:5e180cc180b336cf25e36cbe01ca6cc5d0802bda37125fd49a30cedaaaf8ffeb` |
| DEV | account `632080579751`, `us-east-1`, namespace `sumak-dev`; Config schema 2, Identity unchanged |
| n8n host | account `772355916718`, instance `i-083482e5b7f177dfb` |
| Dataset | synthetic demo users and rules |

The n8n hash method differs from the `6e9ccac` run (sorted compact JSON of
`nodes` and `connections`), so the two hash values are not comparable.

## Publication and deployment

- Images built, scanned (Trivy 0.70.0 HIGH/CRITICAL) and pushed by the manual
  workflow: [identity](https://github.com/sumak-project/sumak-platform/actions/runs/46437220417),
  [config](https://github.com/sumak-project/sumak-platform/actions/runs/46437228061).
- Deployed from an operator workstation through the SSM tunnel with
  `scripts/dev/deploy_dev_service.sh` from a clean clone of the SHA. Helm:
  identity revision 7 -> 8, config 11 -> 12. Migration Jobs completed (Config
  reported no schema change). Running pod image IDs equal the digests, 0
  restarts, `/health/ready` 200. Both services now send
  `X-Content-Type-Options: nosniff` and
  `Cross-Origin-Resource-Policy: same-origin`. Rollback `NOT_RUN`.
- The n8n host was not changed by this run (updated earlier the same day by the
  project owner). Its deployment files and workflow match the SHA, and the three
  containers run the pinned digests
  ([host check](SCRUM-120-dev-gates-b570d59/n8n-host.log)). An unused
  `Caddyfile` remains on the host.
- `api-gateway` (`sha256:0f7f9307...`, source `da23763`) and `bff-admin`
  (`sha256:e3c7c93f...`, source `866905b`) were not redeployed: their module
  sources do not differ from the SHA. They are not built from the frozen SHA and
  are outside the gate components. Gateway `/health/ready` 200; client path
  through the gateway on DEV `NOT_RUN`.
- GitHub deployment workflow: `NOT_RUN` (no in-VPC runner).

## Gate matrix

| Gate | identity-svc | config-svc | n8n |
| --- | --- | --- | --- |
| Unit | PASS | PASS | PASS |
| Architecture | PASS | PASS | NOT_RUN |
| Integration | PASS | PASS | PASS |
| Contract | PASS | PASS | PASS (limit below) |
| Security | **NOT_RUN** (incomplete) | **NOT_RUN** (incomplete) | **FAIL** |
| Load/Stress | PASS (measured) | PASS (measured) | PASS (measured) |

## Unit, Architecture, Integration

`./gradlew :services:identity-svc:check :services:config-svc:check --rerun-tasks --no-build-cache --no-daemon`,
exit 0, [log](SCRUM-120-dev-gates-b570d59/gradle-check.log). Includes
`architectureBoundaryCheck`, Spotless and Testcontainers. Counts come from the
JUnit XML results.

| Suite (failures / errors / skipped) | identity-svc | config-svc |
| --- | --- | --- |
| `test` | 472 (0/0/0), 9 of them `HexagonalArchitectureTest` | 211 (0/0/0), 8 of them `HexagonalArchitectureTest` |
| `integrationTest` | 80 (0/0/0) | 70 (0/0/0) |

n8n unit: `python3 -m unittest -v tests.test_n8n_workflow tests.test_n8n_environments tests.test_n8n_dev_secret_script`,
14 tests, exit 0. n8n Architecture: no architecture check is defined.

## Integration (end to end and n8n)

- `python3 scripts/e2e/run_e2e.py --env dev --mutate --expired`, exit 0: 101
  PASS, 0 FAIL, 1 BLOCKED (subject link, no staff directory), 2 NOT_RUN (wrong
  scope; foreign-environment token).
  [Results](SCRUM-120-dev-gates-b570d59/e2e-dev.json). It changed synthetic DEV
  records (listed in the file) and restored the baseline values.
- `python3 integration/n8n/tests/e2e_local.py`, exit 0, 40 PASS, 0 FAIL against
  a stub Telegram API ([log](SCRUM-120-dev-gates-b570d59/n8n-e2e-local.log)).
  DEV signed delivery returned 200 `SENT`; receipt in the Telegram chat was not
  checked by a person.

## Contract

All contract commands exit 0 ([log](SCRUM-120-dev-gates-b570d59/contract.log)):
matrix check, `generar.py --check`, integrations, traceability, compatibility,
`validar.cjs`, structure review, package tests (3), repository tests (228), and
the official compilers on 7 schema inputs
([evidence](SCRUM-120-dev-gates-b570d59/compilers.json): graphql 16.15.0, buf
1.75.0, AsyncAPI parser 3.6.6, OpenAPI parser 10.0.0). The compiler prerequisite
check first exited 1 because `GITHUB_SHA` was not set; the rerun with it exited
0 (both in the log).

Limit for n8n: the OpenAPI webhook document compiled and request rejection cases
ran, but no check generated from that document validates the live responses.

## Security

| Check | Result |
| --- | --- |
| `run_runtime_security_gate.py` ([JSON](SCRUM-120-dev-gates-b570d59/runtime-security.json), [log](SCRUM-120-dev-gates-b570d59/runtime-security.log)): local authorization tests, live OIDC, deployed ABAC denial, ZAP baseline on `/health/live` of both services | PASS, 5 of 5; ZAP 0 FAIL, 0 WARN on each service. The two local Gradle test calls reused up-to-date results of the full run above |
| Expired, altered and missing token (end-to-end suite) | PASS |
| Secret scan: [PR #137 run](https://github.com/sumak-project/sumak-platform/actions/runs/46433672754), same Git tree as the SHA | PASS; the dependency delta step had no changed Gradle inputs. Image scan at publication PASS |
| Foreign-environment (QA) token rejection | **NOT_RUN**: QA access was outside this run |
| n8n DEV negatives, HSTS and HTTP redirect ([log](SCRUM-120-dev-gates-b570d59/n8n-dev-security.log)) | PASS, 16 of 16 |
| `trivy image --severity HIGH,CRITICAL` (0.76.2) on the three n8n host images ([summary](SCRUM-120-dev-gates-b570d59/n8n-image-scan-summary.json)) | PASS, 0 findings. Known residual: editor assets still bundle `markdown-it` 13 code that the scanner does not see |
| ZAP baseline on the public n8n DEV host ([log](SCRUM-120-dev-gates-b570d59/n8n-dast.log)) | **FAIL**, exit 2: Content-Security-Policy not set (10038) and Permissions-Policy not set (10063), on 3 URLs that return 404. HSTS finding (10035) is gone |

The two n8n findings are new compared with the `6e9ccac` run, which used the
previous proxy. The repository rules treat unlisted ZAP warnings as blocking.
No code, rule file or waiver was changed. ZAP image
`zaproxy/zap-stable@sha256:d0fa70b1d435b883ed66ab97f8b50a5406dc75e9fbaeef80a8884293c8f9437c`.

## Load/Stress

`PASS` means the workload ran, every check succeeded and the repository harness
defaults held (p95 at most 2000 ms, no error). No approved performance threshold
exists; the reviewer decides whether these measurements suffice.

k6 `grafana/k6@sha256:3d8e5c7f1d53ec59408c2ffbd9943602a0985ffcbd4a2430ec00f3ffca89796e`,
[script](SCRUM-120-dev-gates-b570d59/load/grpc-load.js), all four runs exit 0.
Real gRPC reads authorized with a synthetic token; a request without a token had
to return `UNAUTHENTICATED`. Load: 5 users, 60 s. Stress: ramp to 20 users, 70 s.

| Run | gRPC iterations | approx. calls/s | p50 / p95 / p99 / max ms | Failed checks | Service CPU, memory (one sample) |
| --- | --- | --- | --- | --- | --- |
| Identity load | 950 | 31 | 104 / 119 / 142 / 266 | 0 of 1921 | 274m, 296Mi |
| Config load | 922 | 30 | 108 / 125 / 145 / 269 | 0 of 1865 | 299m, 281Mi |
| Identity stress | 2875 | 82 | 102 / 113 / 130 / 184 | 0 of 5818 | 316m, 313Mi |
| Config stress | 2834 | 80 | 104 / 114 / 126 / 307 | 0 of 5736 | 311m, 281Mi |

Summaries (token field removed) and `kubectl top` samples are in
[load/](SCRUM-120-dev-gates-b570d59/load/). No `ERROR` line in either service
log and 0 restarts. No mutation load. No saturation point was reached or sought.

n8n: `load_webhook.py --requests 100 --concurrency 5`, one `deliveryId`, exit 0
twice: p50/p95/max 317/569/913 ms and 303/620/954 ms (96 `SENT`, 4
`IN_PROGRESS`, one send each). Ten distinct deliveries at concurrency 2: all
`SENT`, p50 711 ms, max 764 ms.
[Host samples](SCRUM-120-dev-gates-b570d59/n8n-host-resources.txt) during the
second run: n8n peak sampled CPU 125 %, memory under 540 MiB of 1.865 GiB.

Limits: one workstation, latency includes the SSM tunnel or public network, one
replica each, one synthetic token, short duration. No capacity claim.

## Open items

| Item | Who acts |
| --- | --- |
| n8n nginx: add `Content-Security-Policy` and `Permissions-Policy` (new SHA, host update, rerun), or record `WAIVED_WITH_ADR` or a reviewed rule classification | `ldalomoto` decides; delivery fixes; host update by the project owner |
| Foreign-environment token case: with both tunnels open, `python3 scripts/e2e/run_e2e.py --env dev --foreign-env qa` | `ldalomoto` runs or authorizes it |
| n8n Architecture gate: define it or waive | `ldalomoto` |
| Review load measurements and the n8n contract limit; DEV acceptance | `ldalomoto` |
| QA promotion of an accepted candidate (`NOT_RUN`; nothing changed in QA or PROD) | gated pull request, `ldalomoto` approval |
