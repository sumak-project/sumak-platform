# SCRUM-170 DEV verification

Executed 2026-11-30, about 09:25Z-09:36Z, by an agent under delegated authority,
from an operator workstation through SSM bastion tunnels (path described in
`SCRUM-156-163-dev-deploy.md`). STS verified: DEV `632080579751`, QA
`043043557437`. QA was used only for the foreign token (reads and a demo login);
nothing was deployed or changed there. PROD not accessed. No Terraform, no
secret changes.

## Deployment (identity-svc only)

| Item | Value |
| --- | --- |
| Source revision | `e48a2fb4f41c2475ca321ff60bbc5f052181845e` |
| Image digest | `sha256:79bef5729e62eabfba4c1d59a3b26a3237ad03e2455a2e20ee3e9655e320d91c` (tag `git-e48a2fb...` observed in DEV ECR) |
| Publication | Actions run `46388162018`, Trivy PASS (reported by the requester, not rechecked) |
| Previous digest | `sha256:235cddb52b859a7a4978a5675f7629675c7d7b96ac76dfe630373e03f6621408` |
| Helm revision | 5 -> 6, `deployed`; rollback target 5, not needed |
| Pod | 1/1 Running, 0 restarts |
| `/health/live`, `ready`, `startup` | 200 `UP` |

`helm upgrade` used `config/dev/identity-svc-values.yaml` plus the digest, with
`--atomic --cleanup-on-fail --wait --history-max 5`. The live user-supplied
values matched that file except for the digest, before and after. The rendered
manifest also differed from the live one by `enableServiceLinks: false`, which
comes from the current shared chart. No migration resources changed between the
two source revisions, so no migration Job ran; the ConfigMap and Secret were not
touched. `config-svc` was not redeployed.

## End-to-end suite

```bash
python3 scripts/e2e/run_e2e.py --env dev --foreign-env qa --mutate --expired --report dev.json
python3 scripts/e2e/run_e2e.py --env dev --foreign-env qa --report dev-repeat.json
```

| Run | PASS | FAIL | BLOCKED | NOT_RUN | Exit |
| --- | --- | --- | --- | --- | --- |
| Full, 09:27:58Z-09:33:41Z | 105 | 0 | 1 | 1 | 0 |
| Read-only repeat, 09:33:52Z-09:34:47Z | 73 | 0 | 1 | 3 | 0 |

Per-test results of the full run: [DEV](SCRUM-170-e2e-dev-e48a2fb.json).

QA-16 (QA token against DEV), `UNAUTHENTICATED` expected and observed in both runs:

| Case | Full | Repeat |
| --- | --- | --- |
| identity `MyAdminIdentity` | PASS | PASS |
| identity `SetInstitutionalUserStatus` | PASS | PASS |
| config `AgeThresholds` | PASS | PASS |
| config `UpdateAgeThresholds` | PASS | PASS |

The identity log of the new pod had no `PROVIDER_UNAVAILABLE` entry and no
`ERROR` line after both runs.

## Not passed

- `BLOCKED`: successful `LinkInstitutionalUser` and its replay. The deployed
  `UnavailableStaffDirectory` verifies no subject.
- `NOT_RUN`: wrong-scope denial. Scopes are not enforced for Super Administrator.
- Repeat run only, `NOT_RUN` by choice of options: mutating flows, expired token
  (both passed in the full run).
- `NOT_RUN`: QA verification of this fix, rollback, GraphQL/BFF, load, DAST,
  Telegram delivery, GitHub deployment workflow.

## Mutations (synthetic DEV records only)

| Record | Change |
| --- | --- |
| `demo-works-admin` account `...00a2` | suspend (from version 5), reactivate, revoke roles, restore |
| `AGE_THRESHOLDS` | v8 `voteAge` 19, v9 restore to 16/18/14 (registration/vote/incident) |

The DEV notification webhook was enabled in the earlier runs, so these
publications may have produced Telegram messages.
