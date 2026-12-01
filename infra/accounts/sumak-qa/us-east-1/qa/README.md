# SUMAK isolated QA runtime

SCRUM-157 defines a minimal, isolated QA runtime in account `043043557437`,
`us-east-1`. It is derived from the reviewed DEV roots while using only QA
resources, profile, state bucket, VPC, ECR repositories, namespace and data.
It contains no DEV state references or cross-account dependencies.

## Scope

Roots are applied in dependency order: `state-backend`, `network`,
`network-boundaries`, `ecr`, `ecr-platform`, `bastion`, `eks`, `admin-access`,
and `postgresql`. The `alb` root (SCRUM-167) is the public entry for GraphQL
through api-gateway; identity-svc and config-svc expose gRPC only internally.
See `alb/README.md`.

The VPC is `10.20.0.0/16` with public ingress, private application/EKS, and
private data subnets across three AZs. EKS uses exactly three private `t3.large`
nodes (6 vCPU); the SSM bastion is the only additional planned EC2 instance,
leaving Learner Lab capacity below 9 instances/32 vCPU and preserving room for
one n8n instance. The database module limits RDS to `db.t3.medium` and forces
private, encrypted PostgreSQL. No IAM role is created.

## Prerequisites and blocker

Before every plan or apply export `AWS_CONFIG_FILE=~/.aws/config-claude` and
`AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude`, then run
`aws sts get-caller-identity --profile sumak-qa`; it must return account
`043043557437`. Read-only discovery on 2026-11-29 found `LabRole`, no existing
EKS clusters, and no roles matching `LabEksClusterRole` or `LabEksNodeRole`.
Therefore EKS cannot be applied until Learner Lab provides those pre-provisioned
roles. Do not create substitute IAM roles.

Use only immutable image digests. `scripts/qa/deploy_qa_platform.sh` deploys
demo-only in-cluster Kafka and Keycloak, and `deploy_qa_service.sh` deploys the
two services after private database bootstrap. The platform remains synthetic,
non-production evidence; Kafka/Keycloak are intentionally demo dependencies
(plaintext in-cluster, no persistence/replication).

## Validation and apply order

Run `terraform fmt -check -recursive infra`, backend-free `init` and `validate`
for each root, inspect each plan, run `trivy config infra` and
`python3 -m unittest discover -s tests -v`. See
`infra/evidence/SCRUM-157-qa-runtime.md` for exact ordered commands and results.

## Public ingress

The only public entry is the [ALB root](alb/README.md). The earlier Caddy path
(SCRUM-136, record in `infra/evidence/SCRUM-136-qa-public-ingress.md`) was removed
on 2026-11-30 with its NAT gateway, so the application subnets have no internet
egress again. The reserved address `100.57.125.187` stays allocated, unattached
and outside Terraform.
