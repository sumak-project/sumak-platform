# SCRUM-76 / SCRUM-94 / SCRUM-122 end-to-end gRPC regression

Executed 2026-11-29, 22:10Z-22:17Z, by an agent under delegated authority,
through SSM bastion tunnels. STS verified: DEV `632080579751`, QA
`043043557437`. PROD not accessed. No Terraform, no deployment.

Suite `scripts/e2e/run_e2e.py` at branch commit
`40b23a84783f3f17c5e85bab7c28079274486049` (squashed on merge). Service source
revision of the deployed images: `f2e48e184d59eba6a1073421d363128754202523`
(promotion record `SCRUM-162-qa-deploy.md`).

| Service | Digest running in DEV and QA |
| --- | --- |
| identity-svc | `sha256:235cddb52b859a7a4978a5675f7629675c7d7b96ac76dfe630373e03f6621408` |
| config-svc | `sha256:b2076a736a003f46b0e1a555b24a3825586d51fe8b6fc310fb49e0043e1f898e` |

## Commands

```bash
python3 scripts/e2e/run_e2e.py --env dev --foreign-env qa --mutate --expired --report dev.json
python3 scripts/e2e/run_e2e.py --env qa --foreign-env dev --mutate --expired --report qa.json
```

Both exited with failures present. Per-test results and mutation timestamps:
[DEV](SCRUM-76-e2e-dev-40b23a8.json), [QA](SCRUM-76-e2e-qa-40b23a8.json).

| Environment | PASS | FAIL | BLOCKED | NOT_RUN | Result |
| --- | --- | --- | --- | --- | --- |
| DEV | 103 | 2 | 1 | 1 | **FAIL** |
| QA | 105 | 2 | 1 | 1 | **FAIL** |

QA has two more cases because it had no age threshold rule before the run.

## Failures

`auth <other env> token (QA-16)` on `config AgeThresholds` and
`config UpdateAgeThresholds`, in both environments: expected `UNAUTHENTICATED`,
got `UNAVAILABLE AUTHORIZATION_UNAVAILABLE`. The token is rejected and nothing
is read or changed, but the status is wrong.

Follow-up probe at 22:16Z (outside the reports): with a token of the other
environment, `identity MyAdminIdentity` answered `UNAUTHENTICATED` the first
time and `UNAVAILABLE AUTHENTICATION_UNAVAILABLE` on the next call, in both
environments; identity logs show `INVALID_CREDENTIALS` followed by
`PROVIDER_UNAVAILABLE`. A valid token still worked. So the two identity QA-16
`PASS` rows depend on call order and are not stable. Probable cause (not
verified): identity-svc treats a throttled JWKS refresh for an unknown signing
key as provider unavailability. Not fixed here.

Per the SCRUM-122 criteria, a mandatory failure blocks the qa -> prod promotion
until fixed and rerun, or waived by the reviewer.

## Not passed

- `BLOCKED`: successful `LinkInstitutionalUser` and its replay. The deployed
  `UnavailableStaffDirectory` verifies no subject.
- `NOT_RUN`: wrong-scope denial. Scopes are not enforced for Super Administrator
  (documented in the identity-svc README).
- `NOT_RUN` (not in the reports): session logout revocation, GraphQL/BFF (out of
  sprint scope), load, DAST, Telegram delivery.

## Mutations (synthetic records only)

| Record | DEV | QA |
| --- | --- | --- |
| `demo-works-admin` account `...00a2` | suspend, reactivate, revoke roles, restore; version 1 -> 5 | same |
| `AGE_THRESHOLDS` before | version 5: 16/18/14 | no rule |
| Published | v6 `voteAge` 19 (22:13:06Z), v7 restore (22:13:08Z) | v1 16/18/14 (22:13:03Z), v2 `voteAge` 19 (22:13:05Z), v3 restore (22:13:07Z) |
| After | 16/18/14, version 7 | 16/18/14, version 3 |

Times in "Published" are `effectiveFrom`; ages are registration/vote/incident.
Account ends `ACTIVE` with its `WORKS_AND_FINANCE_ADMINISTRATOR` / `GLOBAL`
role. Audit, idempotency and outbox rows remain. DEV has the notification
webhook enabled, so its publications may have produced Telegram messages.

After the runs all service pods were Running with 0 restarts.
