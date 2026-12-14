# SCRUM-120 QA deployment of the promoted commit 4c34ff2

2026-11-30, about 20:34Z-21:00Z. Manual deployment by an agent; QA account `043043557437` verified by STS.
Synthetic data only. PROD not accessed.

## Promotion

- PR #149 merged by fast-forward: `qa` = `4c34ff2220bad663487ff654f0b42332d0dc744e` (push run by the owner).
- `qa-promotion-approval` approved by `ldalomoto` (run `46499693665`).

## Deployment

- Images copied registry to registry from DEV ECR; digests unchanged:
  - identity-svc `sha256:ac754e8dc46db67ae3415c577b4ad43d0e10ea3f7a5c698cb4f461a3a73375a3`
  - config-svc `sha256:9b3533c5a436af3d097c692411c12bd8e3f43818c9ade2663e419528f9aa43bc`
- ECR basic scan in QA: 3 MEDIUM per image, no HIGH or CRITICAL reported.
- `scripts/qa/deploy_qa_service.sh` for both; migration Jobs completed; rollouts succeeded.
  config-svc got the QA webhook URL (notification sender enabled).
- api-gateway, bff-admin and the shared n8n host were not redeployed.
- Previous digests (rollback reference): identity `sha256:235cddb5...6408`, config `sha256:b2076a73...898e`.

## Checks

| Check | Result |
| --- | --- |
| Pods ready, 0 restarts, expected digests | PASS |
| `/health/live`, `ready`, `startup` for both services | PASS (200) |
| Public `https://alomotolenninqa1.distribuidauce.org/health` from the operator address | PASS (200) |
| `run_e2e.py --env qa --foreign-env dev --mutate --expired` | 101 PASS, 1 FAIL, 1 BLOCKED, 1 NOT_RUN |
| Rerun `run_e2e.py --env qa --foreign-env dev` | 73 PASS, 0 FAIL, 1 BLOCKED, 3 NOT_RUN |
| config-svc notification records after the mutating run | 2 `SENT` in the service log |
| Telegram receipt of those two messages | NOT_RUN (owner confirmation pending) |

The single FAIL of the first run was `authentication completed: URLError`; the DEV tunnel needed by the
foreign-token case had been started at the same moment. The rerun passed with the tunnel ready.

## Limits

Identity link success stays BLOCKED (`UnavailableStaffDirectory`); wrong-scope denial NOT_RUN. QA load,
DAST and authenticated public GraphQL: NOT_RUN. Rollback not rehearsed for these digests. No deployment
workflow exists for QA.
