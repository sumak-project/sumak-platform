# SCRUM-120 DEV six-gate run for `4c34ff2`

Executed 2026-11-30, 19:24Z-19:49Z, by an agent. Synthetic data only. Same
method as the 38d01b7 run. Raw output (sanitized) is in
[SCRUM-120-dev-gates-4c34ff2/](SCRUM-120-dev-gates-4c34ff2/); the published
record is `promotion-evidence.json` there. This branch is not merged into
`dev`, so the evidence keeps matching the `dev` head.

## Decision

**No acceptance recorded for this SHA.** All six gates are `PASS`; the
reviewer `ldalomoto` has not yet reviewed these results or approved QA.

## Candidate and deployment

Source SHA `4c34ff2220bad663487ff654f0b42332d0dc744e` (tree
`07fe631cac95e0d37844b6fb39532138ea25992c`). Nothing was redeployed or changed
on a host: since `38d01b7` the only change outside `infra/evidence` and
`architecture` is `integration/n8n/DEPLOY_DEV.md`. Service images were built
from `b570d59`. Running DEV image digests equal those in the record; pods ready
with 0 restarts; n8n host file hashes and image digests match the SHA, and the
DEV workflow nodes and connections hash
(`bd809f8822c6ff4832f7b3f4887d64aed4b91c38f683fc9838a249e18791a698`, compact
JSON) equals the source.

## Limits and open cases

| Case | State |
| --- | --- |
| Identity subject link (no staff directory) | BLOCKED |
| Wrong-scope denial (identity, config) | NOT_RUN |
| Live n8n responses validated against OpenAPI | not checked |
| n8n architecture gate | temporary (SCRUM-175) |
| GitHub deployment workflow (no in-VPC runner) | NOT_RUN |
| Mutation load, saturation point | NOT_RUN |

The Security Baseline result comes from the PR #148 run, whose head tree equals
the SHA. Test Suite run 46492685559 on the SHA passed 4 of 4 jobs.

The first n8n security script attempts used a wrong host name (TLS error) and a
wrong path (404 on signed cases); both were operator errors, no request was
delivered, and the run with the correct URL passed 16 of 16.

## Load compared with earlier accepted figures

Earlier acceptances applied to their own SHAs and do not accept this run.

| Measure (ms) | this run | 38d01b7 (message 165) | 56c41c8 (message 144) |
| --- | --- | --- | --- |
| Services, highest p95 | 184 | 140 | at most 204 |
| Services p99: identity load, config load, identity stress, config stress | 308, 205, 195, 139 | 191, 199, 307, 225 | 202, 308, 239, 221 |
| Services max, same order | 323, 551, 373, 261 | 344, 309, 455, 856 | 272, 312, 605, 503 |
| n8n run 1 p50 / p95 / max | 335 / 694 / 894 | 348 / 755 / 1105 | 323 / 694 / 970 |
| n8n run 2 p50 / p95 / max | 344 / 654 / 890 | 592 / 986 / 1607 | 332 / 675 / 860 |
| n8n distinct p50 / max | 777 / 872 | 752 / 1896 | 716 / 1040 |

The quoted baseline (services p95 at most 204 ms, n8n p95 below 0.7 s, no
failures) holds. Some tail values exceed the `56c41c8` run: identity load p99
and max, config load max, n8n run 2 max and distinct p50.

Single samples under load: identity 27m / 313Mi (load) and 56m (stress), config
38m / 301Mi (load) and 36m (stress). n8n sampled peak CPU 107 %, memory at most
507 MiB. One workstation, one replica, short duration; no capacity claim.
