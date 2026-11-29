# SCRUM-121 QA post-deployment health and rollback checks

Executed 2026-11-29, 21:46Z-21:54Z, by an agent under delegated authority.
QA AWS account `043043557437` (STS verified), EKS `sumak-qa`, namespace
`sumak-qa`, through an SSM bastion tunnel (`tunnel.sh qa`). PROD not accessed.

Source revision `f2e48e184d59eba6a1073421d363128754202523`. QA deployment
approval: `qa-promotion-approval` approved by `ldalomoto` on workflow run
`46297484592`; deployment record `SCRUM-162-qa-deploy.md`.

## Digests

| Service | QA running (before and after) | DEV running | DEV promotion evidence |
| --- | --- | --- | --- |
| identity-svc | `sha256:235cddb52b859a7a4978a5675f7629675c7d7b96ac76dfe630373e03f6621408` | equal | equal |
| config-svc | `sha256:b2076a736a003f46b0e1a555b24a3825586d51fe8b6fc310fb49e0043e1f898e` | equal | equal |

Sources: `kubectl get deploy` and pod `imageID` in both clusters;
`SCRUM-148-dev-promotion-evidence-f2e48e1....json`.

## Health before rehearsal (PASS)

- `kubectl rollout status`: successfully rolled out, both deployments.
- `GET /health/live`, `/health/ready`, `/health/startup` (port forward):
  HTTP 200 `{"status":"UP"}` for both services.
- Configured probes: liveness `/health/live`, readiness `/health/ready`,
  startup `/health/startup`.
- Service pods Ready, 0 restarts. No namespace events; 0 ` ERROR ` log lines.

## Helm rollback rehearsal (PASS)

Only revision 1 existed, so revision 2 was created with the same chart
(`sumak-service-0.1.0`, rendered manifest identical to the live revision 1),
same values and digest, adding one pod annotation to force a real rollout:

```bash
helm upgrade <release> infra/helm/service -n sumak-qa --reuse-values \
  --set-string 'podAnnotations.sumak\.io/rollback-rehearsal=scrum-121' \
  --atomic --wait --timeout 4m --history-max 5
helm rollback <release> 1 -n sumak-qa --wait --timeout 4m
```

ConfigMaps and Secrets were last changed before the original pods started and
were not modified.

| Service | Upgrade to rev 2 | Rolled out | Rollback to rev 1 | Rolled out | Final revision |
| --- | --- | --- | --- | --- | --- |
| identity-svc | 21:47:32Z | 21:48:05Z | 21:48:07Z | 21:48:34Z | 3, `Rollback to 1`, deployed |
| config-svc | 21:48:39Z | 21:49:01Z | 21:49:03Z | 21:49:25Z | 3, `Rollback to 1`, deployed |

After each rollback: user values and manifest equal to revision 1 (`diff`
empty), annotation removed, same digest, new pod Ready with 0 restarts.

## Final state (PASS, 21:54Z)

Both services Ready, 0 restarts, same digests, all three health endpoints 200
`UP` for each. 0 ` ERROR `/` WARN ` log lines at 21:49Z. Kafka and Keycloak
Running and Ready.

## Observations

- Warning events `Unhealthy` (connection refused) for startup/readiness
  probes appeared on new or replaced pods during the rollouts.
- One readiness failure with HTTP 503 on the original identity-svc pod
  (`...-k9cnf`) at about 21:47:36Z, just after the upgrade began. Cause not
  determined; availability during the rollout was not measured.

## Not covered

- Rollback to a different image or application version: `NOT_RUN`.
- Database migration rollback: `NOT_RUN` (no migration ran in the rehearsal).
- Zero-downtime / RTO measurement: `NOT_RUN`.
- Functional regression, load and DAST in QA: `NOT_RUN` (SCRUM-122/147).
- QA n8n notification: `NOT_RUN` (webhook settings unset).
- Predecessors SCRUM-120 and SCRUM-126 were not closed when this ran.
