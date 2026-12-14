# SCRUM-158 PROD runtime infrastructure (academic simulation)

Account `369879349549` (`sumak-prod-core`), `us-east-1`, 2026-11-29. Synthetic
simulation only. Infrastructure and database provisioned; **no service is
deployed to PROD** (user direction: only after DEV and QA are validated and the
PROD approval is given).

## Configuration

`infra/accounts/sumak-prod-core/us-east-1/prod` mirrors the QA roots (same module
sizes) with PROD names, VPC `10.30.0.0/16`, physical zones `use1-az4/az6/az1`,
ECR `sumak/prod/*` and state bucket
`sumak-prod-tfstate-369879349549-us-east-1`. Also: PROD account ID in
`infra/accounts-map.yaml` and `scripts/prod/bootstrap_prod_database.sh`.

## Pre-apply checks (read-only)

STS matched the account and was re-checked before each plan and apply. Only the
default VPC, the default security group, the `vockey` key pair, the unattached
Elastic IP and three pre-existing Lambda log groups were observed among the
queried resource types; no S3 bucket, EC2 instance, EKS cluster, RDS instance,
ECR repository or secret. One optional quota query
(`servicequotas:GetServiceQuota`) was denied by IAM and was not retried.

## Applied

Every applied plan was create-only (checked on the plan JSON before apply).

| Root | Added | Plan afterwards (`-lock=false`) |
| --- | --- | --- |
| state-backend (local state, then migrated to S3) | 2 | no changes |
| network | 32 | no changes |
| network-boundaries | 11 | no changes |
| ecr | 4 | no changes |
| ecr-platform | 4 | no changes |
| bastion | 8 | no changes |
| eks | 8 | no changes |

Observed: cluster `sumak-prod` ACTIVE (1.36, private endpoint only); node group
`sumak-prod-general` ACTIVE, desired 3 x `t3.large`, no health issues; one
`t3.small` bastion; no instance with a public IP. Elastic IP `3.214.205.146`
remains unattached; the default VPC was not modified.

Local checks: `terraform fmt -check -recursive infra` PASS;
`python3 -m unittest discover -s tests` 196 tests, 1 skipped, PASS (run before
this file was written); `trivy config` (0.76.2, HIGH/CRITICAL) on the PROD tree
reported no findings.

## Completion (user-run apply, about 21:40Z-21:58Z)

The user applied the saved create-only plans for `admin-access` and
`postgresql`. Afterwards:

- `terraform plan -lock=false -detailed-exitcode`: no changes in both roots.
- `scripts/prod/bootstrap_prod_database.sh` over the SSM bastion with
  `sslmode=verify-full`: new PROD passwords stored in the four
  `rds-core-prod/*` secrets. Values were not printed.
- Through `tunnel.sh prod`: `identity_runtime` and `config_runtime` connected to
  their own databases; `kubectl get nodes` showed 3 nodes Ready.

## NOT_RUN

Platform (Kafka/Keycloak) and identity/config deployment, image copy or push,
service health, load, rollback, ingress/TLS/DNS, PROD n8n. No data or secret was
copied from DEV or QA.
