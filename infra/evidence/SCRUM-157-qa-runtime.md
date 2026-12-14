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
The pre-provisioned `LabEksClusterRole` and `LabEksNodeRole`
roles exist in the account (names carry a Learner Lab prefix). An earlier draft
reported them missing; that was a lookup error.

## Ordered apply commands

The state backend is created first with a temporary local backend override and
then migrated (`init -migrate-state`).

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


## Applied 2026-11-29 (delegated authority of the project owner)

STS account `043043557437`. Saved plans reviewed by the operator agent before
each apply; every plan was create-only.

Post-apply plans of all nine roots: no changes.

| Root | Result |
| --- | --- |
| state-backend | 2 added; state migrated to S3; plan afterwards without changes |
| network | 32 added |
| network-boundaries | 11 added |
| ecr / ecr-platform | 4 + 4 added |
| bastion | 8 added |
| eks | 8 added; node group ACTIVE, 3 nodes Ready |
| admin-access | 2 added |
| postgresql | 11 added; database roles bootstrapped over the SSM tunnel |

Kafka and Keycloak were copied from the DEV repositories with identical digests
(`sha256:2d2765883d98ecea28e827d85fb01ec7137995b0b800b84c56db135032ae8481`,
`sha256:907d0dabb8cac6b5dbf7bf528a88c8dffd331377e38d41209f609672a20e9dbe`),
Trivy HIGH/CRITICAL with fixes available: PASS; both pods Running. Secrets were
generated inside QA; no data or secret was copied.

`NOT_RUN`: identity and config deployment (waits for the QA promotion approval), service health,
rollback, TLS/DNS, QA n8n.
