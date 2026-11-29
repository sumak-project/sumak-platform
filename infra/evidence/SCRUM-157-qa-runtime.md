# SCRUM-157 — isolated QA runtime configuration

## Delivered configuration

A QA-only Terraform tree exists at `infra/accounts/sumak-qa/us-east-1/qa` for
state, network, network boundaries, ECR application/platform repositories,
private EKS, SSM bastion/admin path, and private PostgreSQL. It reuses
`infra/modules`, uses VPC `10.20.0.0/16`, and contains no DEV account ID, state
bucket, remote state reference, VPC CIDR, ECR namespace, secret, or data path.
No ALB is configured because this bounded runtime requires only internal gRPC
for identity-svc and config-svc.

QA Helm values and demo platform manifests are under `config/qa` and
`infra/k8s/qa`. `scripts/qa` is environment-scoped from the DEV operational
pattern and preserves digest validation, account checks, secret redaction,
private database use, bounded Helm rollout, and optional Kafka/Keycloak wiring.

## Read-only AWS evidence (2026-11-29)

`aws sts get-caller-identity --profile sumak-qa` returned account `043043557437`.
`aws iam list-roles` found only `LabRole` among matching EKS/Lab role names;
`aws eks list-clusters` returned no clusters. The required pre-provisioned
Learner Lab EKS cluster and node roles were not discovered. EKS plan/apply is
blocked; no substitute IAM roles may be created.

## Exact ordered apply commands

Run only after explicit authorization and after the EKS-role blocker is resolved:

```bash
export AWS_CONFIG_FILE=~/.aws/config-claude AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude
aws sts get-caller-identity --profile sumak-qa
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/state-backend init -backend=false
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/state-backend apply
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/network init
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/network apply
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/network-boundaries init
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/network-boundaries apply
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/ecr init && terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/ecr apply
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/ecr-platform init && terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/ecr-platform apply
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/bastion init && terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/bastion apply -var='existing_running_ec2_count=<observed>' -var='existing_running_vcpu_count=<observed>'
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/eks init && terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/eks apply -var-file=<protected-qa-eks.tfvars>
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/admin-access init && terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/admin-access apply
terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/postgresql init && terraform -chdir=infra/accounts/sumak-qa/us-east-1/qa/postgresql apply -var-file=<protected-qa-postgresql.tfvars>
```

No apply was run for this ticket. Runtime deployment, database bootstrap,
image scanning, and service health checks are `NOT_RUN`.
