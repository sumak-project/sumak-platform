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

`postgresql` inputs: network and security group outputs of the `network`, `eks`
(cluster security group, for both services) and `bastion` stacks.

## Exceptions

- Deployment runs from an operator workstation through SSM port forwarding, not
  from the GitHub workflows: hosted runners cannot reach the private endpoint.
  The `dev` GitHub environment approval is therefore not exercised.
- Image scan ran locally with `aquasec/trivy:0.70.0`, same policy as the
  publication workflow.
- Services connect with `sslmode=require` (encrypted, server certificate not
  verified). The bootstrap used `verify-full`.
- PostgreSQL ingress is shared by both services (EKS cluster security group).

## Evidence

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

`NOT_RUN`: authenticated calls (no OIDC issuer), Kafka delivery (relay off),
rollback, restore, load, GitHub deployment workflows.
