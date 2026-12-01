# SCRUM-156 / SCRUM-163 — DEV deployment handoff

Account `632080579751`, `us-east-1`, cluster `sumak-dev`, namespace `sumak-dev`.
Synthetic data only. QA and PROD were not touched.

## Resume procedure

1. Verify identity with STS (`sumak-dev` profile).
2. Reach the private API: see the `admin-access` root README.
3. Database (once): apply the `postgresql` root, open an SSM port forward to the
   endpoint on port 5432 and run `scripts/dev/bootstrap_dev_database.sh`.
4. Build, scan (`trivy image --severity HIGH,CRITICAL --exit-code 1`) and push
   each image to `sumak/dev/<service>` as `git-<sha>`.
5. `DB_HOST=<endpoint> scripts/dev/deploy_dev_service.sh identity|config <digest>`.
6. Optional platform: apply the `ecr-platform` root, build, scan and push
   `infra/images/{kafka,keycloak}`, run
   `scripts/dev/deploy_dev_platform.sh <kafka digest> <keycloak digest>`, run
   `infra/k8s/dev/seed_demo_superadmin.sql` on `sumak_identity` (adds both demo users), then repeat
   step 5 so the services receive the broker and issuer settings.

After a Learner Lab restart, check the nodegroup; scaling it to 0 and back to 3
recovered it from `Client.InternalError` launch failures.

`postgresql` inputs: network and security group outputs of the `network`, `eks`
(cluster security group, for both services) and `bastion` stacks.

For the n8n sender, apply the `n8n-connectivity` root and run step 5 for config
with `NOTIFY_WEBHOOK_URL=<webhook_url output of the n8n root>`. Omitting it on a
later redeploy turns the sender off.

## Exceptions

- Deployment runs from an operator workstation through SSM port forwarding, not
  from the GitHub workflows: hosted runners cannot reach the private endpoint.
  The `dev` GitHub environment approval is therefore not exercised.
- Image scan ran locally with `aquasec/trivy:0.70.0`, same policy as the
  publication workflow.
- Services connect with `sslmode=require` (encrypted, server certificate not
  verified). The bootstrap used `verify-full`.
- PostgreSQL ingress is shared by both services (EKS cluster security group).
- Kafka and Keycloak are demo components: plain HTTP and PLAINTEXT inside the
  cluster, no authentication on Kafka, no persistence or replication. Keycloak
  uses an embedded database; a restart re-imports the realm. Its secret
  `keycloak-secrets` was generated in the cluster and holds the demo password.
- Third-party images are repackaged to pass the scan: Keycloak 26.8.2 on the
  patched Alpine JRE with Guava 33.7.2, and `kafka-native` with Alpine updates.
  The unmodified official images had HIGH or CRITICAL findings.

## Evidence

### GitHub workflow support (SCRUM-156)

The manual DEV ECR publication and Helm deployment workflows support both
`config-svc` and `identity-svc`. They select only the reviewed Dockerfile,
repository, Helm release, and values file for the requested service. Deployment
accepts only a validated immutable digest. Because the EKS API is private,
`dev-helm-deploy.yml` defaults to the labelled in-VPC self-hosted runner
(`self-hosted`, `linux`, `x64`, `sumak-dev-vpc`); `github-hosted` remains an
explicit selectable option but cannot reach the private API without reviewed
network connectivity.

GitHub workflow executions for this change are **NOT_RUN**. No AWS write,
publication, deployment, or environment approval was performed for SCRUM-156.

Observed 2026-11-29 about 11:00-11:10 UTC by an operator session.

| Item | identity-svc | config-svc |
|---|---|---|
| Source of the image | `07ad0a4` | `23e4269` |
| ECR digest | `sha256:3fbc0d5674b9fe11a2df3758df46fa49c6a4c25cd02d4b1c8e80874764125c91` | `sha256:3f9b29292aaa5d96a67636857803f3e404cf4de55cdc50267a702e8e7a7663fc` |
| Trivy HIGH/CRITICAL | 0 findings | 0 findings |
| Migration Job | completed, Flyway 1-3 | completed, Flyway 1 |
| Pod | 1/1 Running, 0 restarts | 1/1 Running, 0 restarts |
| `/health/live`, `ready`, `startup` | 200 `UP` | 200 `UP` |

- gRPC (identity, port 9090): health `SERVING`; `MyAdminIdentity` without a
  token returned `UNAUTHENTICATED`.
- RDS `rds-core-dev` (PostgreSQL 16.13, private, encrypted): each runtime role
  can connect only to its own database, has no schema `CREATE` and is not a
  member of the owner role; runtime connections use TLSv1.3.
- Nodegroup `sumak-dev-general`: recovered after scaling 0 to 3; 3 nodes Ready.
- Terraform: `admin-access` and `postgresql` applied; final `postgresql` plan
  shows no changes.
- The first `postgresql` apply was interrupted by a client timeout while RDS was
  being created; the instance was imported into state and reconciled.

### Platform and end-to-end check (about 11:25-11:35 UTC)

| Item | Result |
|---|---|
| Kafka image `sha256:2d2765883d98ecea28e827d85fb01ec7137995b0b800b84c56db135032ae8481` | Trivy 0 findings; pod Running |
| Keycloak image `sha256:907d0dabb8cac6b5dbf7bf528a88c8dffd331377e38d41209f609672a20e9dbe` | Trivy 0 findings; pod Running |
| config-svc redeployed from `77eea41`, digest `sha256:2ba44d028eff36a3382d10138d515dfbcb5bf31e0791950a939f81e188f0c40c` | Trivy 0 findings; ready 200 |
| identity-svc restarted with OIDC and relay | ready 200 |
| Password grant for the synthetic `demo-superadmin` | token issued |
| `MyAdminIdentity`, `InstitutionalUsers` | seeded Super Administrator returned |
| `AssignInstitutionalRoles` (same role, version 1 to 2) | succeeded, including provider session termination |
| Outbox `RoleAssignmentChanged` | `PUBLISHED`; consumed from `sumak.identity.role-assignment-changed.v1` |

Rollback (config-svc, 11:34 UTC): `helm rollback config-svc 1` restored digest
`sha256:3f9b2929...` with ready 200; rolling forward to revision 2 restored
`sha256:2ba44d02...` with ready 200. No schema change between them.

CI's Terraform job (Trivy config scan, KSV-0014) required a read-only root
filesystem for Kafka. After that change (11:40 UTC) the authenticated calls were
repeated and a second `RoleAssignmentChanged` (version 3) was consumed.

The first identity migration Job with the relay enabled did not exit and was
deleted; the script now disables the relay in migration Jobs.

### Config gRPC adapter (SCRUM-161, about 12:05-12:10 UTC)

config-svc redeployed from `d5db20d`, digest
`sha256:ea8479d6f35f1bf56153e33589117d354753e025e74e4714bbba90d8d86b6804`
(Trivy HIGH/CRITICAL: 0 findings; Helm revision 5; 1/1 Running; `live`, `ready`,
`startup` 200). The deploy script now sets the Identity target with plaintext.
Calls through a port forward to port 9090, with a token of `demo-superadmin`:

| Call | Result |
|---|---|
| gRPC health of `ConfigService` | `SERVING` |
| `Configuration` | OK, empty (no revision published) |
| `AgeThresholds`, `GetEffectiveRule` | `NOT_FOUND` (nothing in force) |
| `GetEffectiveRule` without `as_of` | `INVALID_ARGUMENT` |
| `FeatureAvailability`, `UpdateAgeThresholds` | `UNIMPLEMENTED` after authorization |
| `Configuration` without a token, or with an altered token | `UNAUTHENTICATED` |

`NOT_RUN` for this release: a response with data, a caller without the required
role, Identity unavailable (those two are covered only by local tests), rollback.

### Age threshold updates (SCRUM-80, 12:27-12:36 UTC)

config-svc redeployed from `4512a46`, digest
`sha256:8a3340bbed04d2135ea58793ba18917f7735dcf6cc9dde824c6f5a79f2e0c8f6`
(Trivy 0.70.0 HIGH/CRITICAL: 0 findings; Helm revision 6; 1/1 Running; `live`,
`ready`, `startup` 200; demo age bounds 1-120; no new migration). The demo realm
was reapplied, Keycloak restarted and the seed rerun to add the synthetic
`demo-works-admin` (Works and Finance Administrator). All data is synthetic.

| Call (gRPC through a port forward) | Result |
|---|---|
| `AgeThresholds` before any publication | `NOT_FOUND` |
| `UpdateAgeThresholds` without a token | `UNAUTHENTICATED` |
| Same, `demo-works-admin`, before and after data | `PERMISSION_DENIED`; thresholds unchanged |
| Out of bounds, incomplete first publication, past `effective_from` | `INVALID_ARGUMENT` with its reason |
| `demo-superadmin`, first publication 16/18/14 | version 1, `PUBLISHED` |
| Replay; reused command id; stale expected version | version 1; `IDEMPOTENCY_CONFLICT`; `ABORTED` |
| Partial update (vote age 17) | version 2; version 1 stays in force until its start |
| `AgeThresholds` now and `as_of` version 1 | 16/17/14 v2 and 16/18/14 v1 |
| `Configuration`, `GetEffectiveRule`; read by `demo-works-admin` | data returned |
| Database | two revisions with value, responsible account and dates; 2 command receipts |
| Outbox | both `ConfigurationRulePublished` rows `PUBLISHED`, 0 retries |
| Kafka `sumak.config.configuration-rule-published.v1` | versions 1 and 2 consumed, keyed by `ruleId` |

The relay was already enabled by the deploy script. One producer `WARN` about
topic metadata appeared at the first send, when the topic did not exist yet.
`NOT_RUN` for this release: rollback, Identity unavailable, load, restore, n8n
webhook from DEV.

`NOT_RUN` at the earlier deployment: config-svc event delivery and queries, n8n
webhook from DEV (disabled), other identity mutations, identity rollback,
database restore, load, GitHub deployment workflows. Subject linking stays fail-closed (no staff
directory).
