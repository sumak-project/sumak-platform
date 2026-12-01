# SCRUM-162 QA deployment evidence

- Approved source revision: `f2e48e184d59eba6a1073421d363128754202523`.
- QA AWS account verified as `043043557437`.
- DEV read profile verified as account `632080579751`.
- QA image copies used registry-to-registry transfer; source and destination digests matched:
  - `identity-svc`: `sha256:235cddb52b859a7a4978a5675f7629675c7d7b96ac76dfe630373e03f6621408`
  - `config-svc`: `sha256:b2076a736a003f46b0e1a555b24a3825586d51fe8b6fc310fb49e0043e1f898e`
- QA namespace `sumak-qa`: Kafka and Keycloak were Ready before service deployment.
- `identity-svc` and `config-svc` deployed; database migrations completed successfully.
- Both service pods reported Ready, zero restarts, and the expected QA image digest.
- Short-lived local port-forward readiness checks: `identity-svc /health/ready` returned `UP`; `config-svc /health/ready` returned `UP`.
- `NOTIFY_WEBHOOK_URL` was unset; QA n8n notification integration: `NOT_RUN`.
- No public exposure, Terraform apply, AWS resource deletion, permission changes, or cross-environment secret/data copying was performed.

## Smoke checks (coordinator, 2026-11-29 about 19:45Z, local port forwards)

- `infra/k8s/qa/seed_demo_superadmin.sql` applied to `sumak_identity` through an SSM port forward (`sslmode=require`): 4 rows inserted.
- Demo super-admin token issued by QA Keycloak (password grant, in-cluster issuer).
- gRPC identity `MyAdminIdentity`: without token `UNAUTHENTICATED`; with token returned the account and `SUPER_ADMINISTRATOR`/`GLOBAL`.
- gRPC config `AgeThresholds`: without token `UNAUTHENTICATED`; with token `NOT_FOUND AGE_THRESHOLDS_NOT_FOUND` (call passed authentication; no thresholds have been set in QA).
- Denied-role user, GraphQL, thresholds update and QA load/DAST runs: `NOT_RUN`.
