# SCRUM-120 DEV six-gate run for `c70d743`

Executed 2026-11-30/12-01 (about 03:25Z-04:23Z). Synthetic data only. Same method
as the [`38d01b7` run](SCRUM-120-dev-gates-38d01b7.md). Raw output is in
[SCRUM-120-dev-gates-c70d743/](SCRUM-120-dev-gates-c70d743/). The deployed
security gate and the gRPC load/stress runs were started by `ldalomoto`.

**This record refers only to `c70d743dda966b0afd4d85b3531bae6f1fead33c`.
Merging it creates a newer `dev` head that has no gate evidence.**

Decision: **no acceptance or QA approval is recorded yet.**

## Candidate

| Component | Digest |
| --- | --- |
| identity-svc | `sha256:ac754e8dc46db67ae3415c577b4ad43d0e10ea3f7a5c698cb4f461a3a73375a3` |
| config-svc | `sha256:9b3533c5a436af3d097c692411c12bd8e3f43818c9ade2663e419528f9aa43bc` |
| api-gateway with admin web | `sha256:42874c2aa102bf888eb49d20fdb7fbadb8d846481c4bdf3eeaeb567025889aec` |
| n8n / n8n-postgres / n8n-nginx | `sha256:60973547...` / `sha256:79d98b87...` / `sha256:5e180cc1...` |

DEV account 632080579751, EKS `sumak-dev`. Running pod digests equal the table,
0 restarts.

## Gates

| Gate | Result | Observed |
| --- | --- | --- |
| Unit | PASS | Gradle check of identity-svc and config-svc BUILD SUCCESSFUL; n8n 15 tests OK |
| Architecture | PASS | architectureBoundaryCheck tasks and Gradle check OK; n8n 18 tests OK |
| Integration | PASS | integrationTest identity 80, config 70, 0 failures; DEV end to end 105 PASS, 0 FAIL, 1 BLOCKED, 1 NOT_RUN (suite revision `1a9814c`, which differs from the SHA only in the PROD gate workflow, its test and a README) |
| Contract | PASS | package tools, 317 repository tests and official compilers on 7 schemas. The first compiler attempt failed on missing prerequisites; the rerun passed |
| Security | PASS | runtime gate 5 of 5, ZAP 0 FAIL 0 WARN on identity and config; Trivy 0 HIGH/CRITICAL on 6 images; secret scan and dependency review on the same Git tree; n8n DEV negatives 16 of 16 |
| Load/Stress | PASS (identity-svc, config-svc) | see below; n8n NOT_RUN |

| Run | iterations | p95 / p99 / max ms | failed checks |
| --- | --- | --- | --- |
| identity load | 975 | 112 / 127 / 188 | 0 of 1971 |
| identity stress | 2839 | 128 / 168 / 251 | 0 of 5746 |
| config load | 956 | 119 / 145 / 235 | 0 of 1933 |
| config stress | 2870 | 119 / 163 / 266 | 0 of 5808 |

## Limits for the reviewer (none accepted yet for this SHA)

- n8n load: NOT_RUN. `integration/n8n` runtime files are unchanged since
  `38d01b7` (documentation only); its figures are not results for this SHA.
- api-gateway and web: no load test. ZAP baseline on the DEV public entry:
  0 FAIL, 6 WARN (missing headers on 403 and some 200 responses, server version
  header, modern web application). Client and web route checks: 0 failures.
- Subject-link case BLOCKED; wrong-scope denial NOT_RUN.
- Live n8n responses are not validated against the OpenAPI document. The n8n
  architecture gate is temporary (SCRUM-175).
- No approved performance threshold; no capacity claim.
- QA and PROD deployment of this web: NOT_RUN at the time of this record.
