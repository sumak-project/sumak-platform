# SCRUM-157 — QA isolated runtime evidence (read-only / plan-only)

Scope: Terraform + Helm values for an **isolated QA runtime** in AWS account
**sumak-qa `043043557437`, `us-east-1`, profile `sumak-qa`** able to run
`identity-svc` + `config-svc`. Mirrors working DEV roots; reuses
`infra/modules`. **No `terraform apply`, no resource creation, no DEV ARN /
secret / state / network / data reuse, no Jira, no push, no secrets printed.**
`docs/` read-only. Synthetic data only. Branch `feat/SCRUM-157-qa-runtime`,
commit `feat(infra): ... [SCRUM-157]`. All artifacts English.

## AWS identity (read-only) — executed

`export AWS_CONFIG_FILE=~/.aws/config-claude AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude`

```json
$ aws sts get-caller-identity --profile sumak-qa
{ "Account": "043043557437", "Arn": "arn:aws:sts::043043557437:assumed-role/voclabs/...", "UserId": "..." }
```
Account `043043557437` == `infra/accounts-map.yaml` `sumak-qa.accountId`. Only read-only AWS calls made.

## Pre-provisioned roles discovered read-only (`aws iam list-roles`, `aws iam list-instance-profiles`)

- `LabRole` (`arn:aws:iam::043043557437:role/LabRole`); no invented IAM, **no IRSA**, no self-created roles/users/groups, no cross-account `AssumeRole`.
- **`LabEksClusterRole`**: `arn:aws:iam::043043557437:role/<prefix>-LabEksClusterRole-<suffix>` (module-validated `[^/]*LabEksClusterRole[^/]*`, account `043043557437`).
- **`LabEksNodeRole`**: `arn:aws:iam::043043557437:role/<prefix>-LabEksNodeRole-<suffix>` (`[^/]*LabEksNodeRole[^/]*`, account `043043557437`).
- instance profile **`LabInstanceProfile`**. No DEV role reused.
- QA AZs observed `us-east-1a=use1-az6`, `us-east-1b=use1-az1`, `us-east-1c=use1-az2`. Running EC2 at check time: **0**.

## What was delivered

QA roots `infra/accounts/sumak-qa/us-east-1/qa/`: `state-backend`, `network`,
`network-boundaries`, `eks`, `bastion`, `admin-access`, `ecr`, `ecr-platform`,
`postgresql`. Each has `*.tf` + `versions.tf` + committed `.terraform.lock.hcl`.
- `state-backend`: own **`sumak-qa-tfstate-043043557437-us-east-1`**; versioned+encrypted; `use_lockfile=true`; `us-east-1/qa/<root>/...`; no DEV state; no `import` of DEV.
- `network`: `sumak-qa`, **`10.20.0.0/16`**, 3 AZ, public/application/data, non-overlapping with DEV `10.10.0.0/16`.
- `network-boundaries`: `network-security-groups`, QA remote state only; no `0.0.0.0/0` admin; no public DB.
- `eks`: `sumak-qa`, `sumak-qa-general`, `t3.large×3`, private API, no IRSA/IAM, pre-provisioned roles, private AWS API; **no `alb`** (identity/config are private in-cluster gRPC).
- `bastion`+`admin-access`: private SSM `LabInstanceProfile`, no public SSH, bastion↔API 443 only.
- `ecr`/`ecr-platform`: `sumak/qa/{identity-svc,config-svc,keycloak,kafka}`, immutable, scan, AES256, no DEV.
- `postgresql`: `rds-core-qa`, PostgreSQL 16, private, encrypted, `rds.force_ssl`, `sslmode=require`, **not public**, `db.t3.medium`, **at most `medium`**, no Enhanced Monitoring, `rds-core-qa/*` empty secrets, `bootstrap.sql`.
- `config/qa/identity-svc-values.yaml`, `config/qa/config-svc-values.yaml` (QA ECR digest `sha256:...`, no DEV, no secrets; Kafka + Keycloak + gRPC noted).
- `infra/accounts-map.yaml`: `sumak-qa.accountId: "043043557437"` (was `PENDING_ASSIGNMENT`).
- `scripts/dev/deploy_dev_service.sh`, `scripts/dev/deploy_dev_platform.sh`, `scripts/dev/bootstrap_dev_database.sh` **parametrized by environment** (`SUMAK_ENV`/`SUMAK_ACCOUNT_ID`/`SUMAK_REGION`/`SUMAK_NAMESPACE`/`SUMAK_PROFILE`, defaults preserve DEV; no DEV→QA leak; no weakening; no printed secrets; Kafka + Keycloak).
- `tests/test_qa_runtime_boundaries.py`, `tests/test_qa_env_parametrization.py`.
- Runbook `infra/accounts/sumak-qa/us-east-1/qa/README.md` + per-root READMEs. This file.

## Learner Lab v1.2 budget

Max **9 EC2 / 32 vCPU** `us-east-1`; no class larger than `large`; on-demand; no spot/fleet; RDS **at most `medium`** (≤100 GB gp2, no public, no Enhanced Monitoring); no public DB; private SSM; no `0.0.0.0/0`. This QA runtime: **EKS 3×t3.large + bastion t3.small = 4 EC2 / 14 vCPU**, **leaving room for one n8n instance** (1 EC2 + ≥2 vCPU → ≤5 EC2 / ≤16 vCPU); plus `network-security-groups` `alb` SG only. RDS not EC2. `existing_running_ec2_count`/`existing_running_vcpu_count` enforce `+1<=9` / `+2<=32`. Authoritative docs: `docs/06_AWS/01_Cuentas_red_y_capacidad.md`, `docs/06_AWS/03_Mapa_de_recursos_y_dependencias_por_cuenta.md`, `docs/00_Gobierno/04_Fuentes_verificadas_y_omisiones.md`.

## Kafka / Keycloak (from DEV evidence `infra/evidence/SCRUM-156-163-dev-deploy.md`)

- Kafka optional demo `kafka.sumak-qa.svc.cluster.local:9092` PLAINTEXT/no-auth/no-persistence (DEV demo, not production); `*_OUTBOX_RELAY_ENABLED`, `*_KAFKA_BOOTSTRAP_SERVERS`; topics `sumak.identity.role-assignment-changed.v1`, `sumak.config.configuration-rule-published.v1`. `sumak/qa/kafka`.
- Keycloak optional demo OIDC `http://keycloak.sumak-qa.svc.cluster.local:8080`, realm `sumak-qa`, `IDENTITY_OIDC_*`, `identity-svc-admin`, `keycloak-secrets`, embedded DB, synthetic; `sumak/qa/keycloak`. `config→identity` gRPC `identity-svc.sumak-qa.svc.cluster.local:9090`.
- identity `sumak_identity`, config `sumak_config`; `rds-core-qa`; migration/runtime separation; `sslmode=require`, `verify-full` for bootstrap.

## Checks executed — with result (no PASS without output)

- `aws sts get-caller-identity --profile sumak-qa` → **Account 043043557437** (read-only). ✔
- `terraform fmt -check -recursive infra` → **FMT OK** (no diff). ✔
- `terraform -chdir=<each QA root> init -backend=false -input=false` → **initialized; 9 `.terraform.lock.hcl`**. ✔
- `terraform -chdir=<each QA root> validate` → **Success! The configuration is valid** (all 9). ✔
- `trivy config infra --severity HIGH,CRITICAL --exit-code 1` → **exit 0; Clean (no security findings detected)**; no scanner weakening; no `#trivy:ignore` added. ✔
- `python3 -m unittest discover -s tests -v` → **Ran 200 tests; OK** (184 baseline + 16 new QA boundary tests; 3 + 1 self-test issues fixed, not weakened). ✔
- `terraform plan` → **executed on every QA root; honest result, NOT a passing plan**: `terraform init -backend=false` does not initialize `s3`, and on fresh QA no `sumak-qa-tfstate-...` bucket / applied upstream root exists (and `apply` is forbidden here), so `terraform plan` returns `Backend initialization required, please run "terraform init"` and/or remote-state `NoSuchBucket`. A real reviewed `terraform plan` runs after the ordered apply creates the QA bucket + upstream roots with full `terraform init`. Captured logs (uncommitted) `/tmp/opencode/scrum157/plan-*.txt`. NOT_RUN/blocked, not PASS. ✔ (command executed)

## Open blockers

- `terraform plan` review + `apply` blocked: no QA state bucket/applied roots yet + `apply` not permitted in SCRUM-157; re-plan with full `terraform init` after ordered steps 1–3. Ordered apply commands in `README.md` / below.
- n8n instance **not** created; one EC2 slot + ≥2 vCPU reserved. Kafka/Keycloak platform optional/not applied; QA `infra/k8s/qa` realm/images not created (DEV `infra/k8s/dev` parametrized only).
- ECR image build/push not run; digest placeholders `sha256:0…0`. DB bootstrap not run (needs authorized QA master secret + SSM tunnel + RDS CA). `alb` intentionally omitted. No `apply`, no resource creation, no push/Jira.

## Exact ordered apply commands (authorized operator only; NOT run here)

```bash
set -euo pipefail
export AWS_CONFIG_FILE=~/.aws/config-claude AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude
QA=infra/accounts/sumak-qa/us-east-1/qa; PROFILE=sumak-qa; REGION=us-east-1; ACCOUNT=043043557437
aws sts get-caller-identity --profile "$PROFILE"                         # verify Account == $ACCOUNT
# 1. state-backend
terraform -chdir="$QA/state-backend" init -backend=false -input=false
terraform -chdir="$QA/state-backend" apply -input=false                  # creates own QA bucket; local bootstrap state
terraform -chdir="$QA/state-backend" init -input=false -migrate-state -force-copy
# 2. network
terraform -chdir="$QA/network" init -input=false -reconfigure
terraform -chdir="$QA/network" plan -input=false -out=network.tfplan && terraform -chdir="$QA/network" apply network.tfplan
VPC=$(terraform -chdir="$QA/network" output -raw vpc_id)
APP=$(terraform -chdir="$QA/network" output -json subnet_ids_by_tier | jq -c '.application|to_entries|map(.value)')
DATA=$(terraform -chdir="$QA/network" output -json subnet_ids_by_tier | jq -c '.data|to_entries|map(.value)')
# 3. network-boundaries
terraform -chdir="$QA/network-boundaries" init -input=false -reconfigure
terraform -chdir="$QA/network-boundaries" plan -input=false -out=network-boundaries.tfplan && terraform -chdir="$QA/network-boundaries" apply network-boundaries.tfplan
# 4. eks
terraform -chdir="$QA/eks" init -input=false -reconfigure
terraform -chdir="$QA/eks" plan -input=false -out=eks.tfplan -var "private_subnet_ids=$APP" -var 'availability_zones=["us-east-1a","us-east-1b","us-east-1c"]' && terraform -chdir="$QA/eks" apply eks.tfplan
CLUSTER_SG=$(aws eks describe-cluster --profile "$PROFILE" --region "$REGION" --name sumak-qa --query 'cluster.resourcesVpcConfig.clusterSecurityGroupId' --output text)
# 5. bastion
RUNNING_EC2=$(aws ec2 describe-instances --profile "$PROFILE" --region "$REGION" --filters Name=instance-state-name,Values=running --query 'length(Reservations[].Instances[])' --output text)
RUNNING_VCPU=$(aws ec2 describe-instances --profile "$PROFILE" --region "$REGION" --filters Name=instance-state-name,Values=running --query 'Reservations[].Instances[].CpuOptions.[CoreCount,ThreadsPerCore]' --output json | jq '[.[]|.[0]*.[1]]|add // 0')
terraform -chdir="$QA/bastion" init -input=false -reconfigure
terraform -chdir="$QA/bastion" plan -input=false -out=bastion.tfplan -var "existing_running_ec2_count=$RUNNING_EC2" -var "existing_running_vcpu_count=$RUNNING_VCPU" && terraform -chdir="$QA/bastion" apply bastion.tfplan
BASTION_SG=$(terraform -chdir="$QA/bastion" output -raw bastion_security_group_id)
# 6. admin-access
terraform -chdir="$QA/admin-access" init -input=false -reconfigure
terraform -chdir="$QA/admin-access" plan -input=false -out=admin-access.tfplan && terraform -chdir="$QA/admin-access" apply admin-access.tfplan
# 7. ecr
terraform -chdir="$QA/ecr" init -input=false -reconfigure
terraform -chdir="$QA/ecr" plan -input=false -out=ecr.tfplan && terraform -chdir="$QA/ecr" apply ecr.tfplan
# 8. ecr-platform
terraform -chdir="$QA/ecr-platform" init -input=false -reconfigure
terraform -chdir="$QA/ecr-platform" plan -input=false -out=ecr-platform.tfplan && terraform -chdir="$QA/ecr-platform" apply ecr-platform.tfplan
# 9. postgresql
terraform -chdir="$QA/postgresql" init -input=false -reconfigure
terraform -chdir="$QA/postgresql" plan -input=false -out=postgresql.tfplan -var "vpc_id=$VPC" -var "private_data_subnet_ids=$DATA" -var "identity_service_security_group_id=$CLUSTER_SG" -var "config_service_security_group_id=$CLUSTER_SG" -var "admin_security_group_id=$BASTION_SG" && terraform -chdir="$QA/postgresql" apply postgresql.tfplan
# then DB bootstrap + deploy (synthetic data): scripts/dev/bootstrap_dev_database.sh + scripts/dev/deploy_dev_service.sh with SUMAK_ENV=qa SUMAK_ACCOUNT_ID=$ACCOUNT SUMAK_PROFILE=$PROFILE
```

See full operator notes in `infra/accounts/sumak-qa/us-east-1/qa/README.md`. No `apply` performed for SCRUM-157. No `docs/` edits; no secrets; no DEV state.
