# SCRUM-157 — QA isolated runtime (identity-svc + config-svc)

Terraform for an **isolated QA runtime** in AWS account **sumak-qa**
(`043043557437`, `us-east-1`, profile `sumak-qa`) able to run `identity-svc`
and `config-svc`. It **mirrors the working DEV roots** in
the DEV account tree (`us-east-1` / `dev`) and **reuses `infra/modules`**. No
novelty; the DEV lessons in `infra/evidence/SCRUM-156-163-dev-deploy.md` apply.

This ticket is **plan/validation only**: no `terraform apply`, no resource
creation, no DEV ARN, secret, state, network, or data reuse. `docs/` is a
read-only source of truth. See `infra/evidence/SCRUM-157-qa-runtime.md`.

## Roots (mirror DEV)

| Root | Purpose | Reused module |
|---|---|---|
| `state-backend` | Own QA S3 state bucket, versioned + encrypted + lockfile | `terraform-state-backend` |
| `network` | Isolated VPC `10.20.0.0/16`, 3 AZ, public/app/data tiers | `vpc` |
| `network-boundaries` | Security groups + explicit flows | `network-security-groups` |
| `eks` | Private EKS `sumak-qa` + managed node group + private AWS API | `eks-control-plane`, `eks-managed-node-group`, `private-aws-api-connectivity` |
| `bastion` | Private SSM bastion (no public SSH) | `private-ssm-bastion` |
| `admin-access` | bastion <-> private EKS API 443 only | (root-local) |
| `ecr` | `sumak/qa/identity-svc`, `sumak/qa/config-svc` | `ecr-repository` |
| `ecr-platform` | `sumak/qa/keycloak`, `sumak/qa/kafka` | `ecr-repository` |
| `postgresql` | Private PostgreSQL 16 `rds-core-qa`, not public, TLS, `db.t3.medium` | `private-postgresql-capacity` |

**`alb` is not created.** identity-svc and config-svc are private in-cluster
gRPC services; the QA runtime needs no public ingress for them. The
`network-security-groups` module still creates the `alb` security group, but no
ALB resource root is added.

## Account isolation

- QA account `043043557437`; `allowed_account_ids = ["043043557437"]`; `profile = "sumak-qa"`.
- **Own state bucket** `sumak-qa-tfstate-043043557437-us-east-1`, keys `us-east-1/qa/<root>/terraform.tfstate`, `encrypt = true`, `use_lockfile = true`. **No DEV state.**
- VPC `10.20.0.0/16`, **non-overlapping** with DEV `10.10.0.0/16`; no peering / TGW / VPN / cross-account.
- **No DEV ARN, secret, state, network, or data.** QA secrets are created empty and populated via the authorized QA bootstrap; `rds-core-qa/*`.
- `infra/accounts-map.yaml` `sumak-qa` `accountId: "043043557437"`, `role: LabRole`.
- Registered in `infra/accounts-map.yaml`; use only `--profile sumak-qa`.

## Learner Lab v1.2 limits

- **Only pre-provisioned roles**, no invented IAM, no service-account token federation, no self-created users/groups/roles, no cross-account `AssumeRole`. `LabRole`, `LabInstanceProfile`, **`LabEksClusterRole`**, **`LabEksNodeRole`**.
- Pre-provisioned QA names discovered read-only (`aws iam list-roles`, `aws iam list-instance-profiles`):
  - `arn:aws:iam::043043557437:role/<prefix>-LabEksClusterRole-<suffix>`
  - `arn:aws:iam::043043557437:role/<prefix>-LabEksNodeRole-<suffix>`
  - instance profile `LabInstanceProfile`, role `LabRole`.
- **Max 9 EC2 / 32 vCPU** in `us-east-1`. **No EC2 class larger than `large`.** No spot/fleet. On-demand.
- Budget (QA, this runtime): EKS `3 × t3.large` + bastion `t3.small` = **4 EC2 / 14 vCPU**, **leaving room for one n8n instance** (one EC2 slot + ≥2 vCPU) → 5 EC2 / ≤16 vCPU. RDS does not count as EC2.
- **RDS at most `medium`.** `db.t3.medium`, ≤100 GB gp2, not public, encrypted, `rds.force_ssl`, no Enhanced Monitoring.
- **Private networking.** Private EKS API; private SSM bastion; no public SSH; no `0.0.0.0/0` admin; no public database. Amazon Linux 2023 bastion; IMDSv2.

## Kafka / Keycloak needs (from DEV; apply lessons, keep minimal)

- identity-svc + config-svc own `sumak_identity` / `sumak_config` in `rds-core-qa`.
- **Kafka** (optional demo platform): `ecr-platform` `sumak/qa/kafka`; in-cluster `kafka.sumak-qa.svc.cluster.local:9092`, PLAINTEXT, no auth, no persistence (DEV demo, not production); `identity`/`config` outbox relay `*_OUTBOX_RELAY_ENABLED=true`, `*_KAFKA_BOOTSTRAP_SERVERS`. Topics `sumak.identity.role-assignment-changed.v1`, `sumak.config.configuration-rule-published.v1`.
- **Keycloak** (optional demo OIDC): `ecr-platform` `sumak/qa/keycloak`; `http://keycloak.sumak-qa.svc.cluster.local:8080`, realm `sumak-qa`, `IDENTITY_OIDC_*`, admin client `identity-svc-admin`, secret in K8s Secret `keycloak-secrets`, synthetic data only.
- **config→identity gRPC**: `CONFIG_IDENTITY_GRPC_TARGET=identity-svc.sumak-qa.svc.cluster.local:9090`, `CONFIG_IDENTITY_GRPC_ALLOW_PLAINTEXT=true`.
- `config/qa/identity-svc-values.yaml` + `config/qa/config-svc-values.yaml`; image **digest** `sha256:...`, no tags; no secrets in values.

## Helm / QA env parametrization

`scripts/dev/deploy_dev_service.sh`, `scripts/dev/deploy_dev_platform.sh`,
`scripts/dev/bootstrap_dev_database.sh` are **parametrized by environment**
with DEV-preserving defaults: `SUMAK_ENV` (default `dev`, QA `qa`),
`SUMAK_ACCOUNT_ID` (DEV-preserving default for DEV scripts; QA `043043557437`),
`SUMAK_REGION` (`us-east-1`), `SUMAK_NAMESPACE` (`sumak-$SUMAK_ENV`),
`SUMAK_PROFILE`, derived `sumak-$SUMAK_ENV`, `rds-core-$SUMAK_ENV`,
`config/$SUMAK_ENV`, `infra/k8s/$SUMAK_ENV`, `SUMAK_ENVIRONMENT`. No DEV value
leaks into QA; secrets never printed. Helm values for QA are `config/qa/*`.

## Validation (read-only + local; no apply)

```bash
export AWS_CONFIG_FILE=~/.aws/config-claude AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude
aws sts get-caller-identity --profile sumak-qa                 # must be 043043557437
QA=infra/accounts/sumak-qa/us-east-1/qa
terraform fmt -check -recursive infra/accounts/sumak-qa
for root in state-backend network network-boundaries eks bastion admin-access ecr ecr-platform postgresql; do
  terraform -chdir="$QA/$root" init -backend=false -input=false -no-color
  terraform -chdir="$QA/$root" validate -no-color
  terraform -chdir="$QA/$root" plan -no-color -input=false     # see blocker note below
done
trivy config infra --severity HIGH,CRITICAL --exit-code 1
python3 -m unittest discover -s tests -v
```

**`terraform plan` on a fresh QA account:** `terraform init -backend=false`
does not initialize the `s3` backend, and no QA state bucket or applied
upstream root exists yet (and no `apply` is permitted here), so `terraform
plan` reports `Backend initialization required` / remote-state `NoSuchBucket`.
A real reviewed `terraform plan` runs **after** the ordered apply below creates
the QA state bucket and upstream roots, with `terraform init` (not
`-backend=false`) + `terraform plan`. Nothing is claimed `PASS` from a blocked
plan. `terraform init -backend=false` + `terraform validate` **do** pass.

## Exact ordered apply commands (authorized operator only; NOT run here)

```bash
set -euo pipefail
export AWS_CONFIG_FILE=~/.aws/config-claude AWS_SHARED_CREDENTIALS_FILE=~/.aws/credentials-claude
QA=infra/accounts/sumak-qa/us-east-1/qa
PROFILE=sumak-qa; REGION=us-east-1; ACCOUNT=043043557437

aws sts get-caller-identity --profile "$PROFILE"          # verify Account == $ACCOUNT

# 1. QA state backend (bootstrap root with local backend, then migrate remote)
terraform -chdir="$QA/state-backend" init -backend=false -input=false
terraform -chdir="$QA/state-backend" apply -input=false                       # creates own QA bucket; local bootstrap state
terraform -chdir="$QA/state-backend" init -input=false -migrate-state -force-copy   # migrate into own S3 backend

# 2. network
terraform -chdir="$QA/network" init -input=false -reconfigure
terraform -chdir="$QA/network" plan -input=false -out=network.tfplan
terraform -chdir="$QA/network" apply network.tfplan
VPC=$(terraform -chdir="$QA/network" output -raw vpc_id)
APP=$(terraform -chdir="$QA/network" output -json subnet_ids_by_tier | jq -c '.application|to_entries|map(.value)')
DATA=$(terraform -chdir="$QA/network" output -json subnet_ids_by_tier | jq -c '.data|to_entries|map(.value)')

# 3. network-boundaries
terraform -chdir="$QA/network-boundaries" init -input=false -reconfigure
terraform -chdir="$QA/network-boundaries" plan -input=false -out=network-boundaries.tfplan
terraform -chdir="$QA/network-boundaries" apply network-boundaries.tfplan

# 4. eks
terraform -chdir="$QA/eks" init -input=false -reconfigure
terraform -chdir="$QA/eks" plan -input=false -out=eks.tfplan \
  -var "private_subnet_ids=$APP" -var 'availability_zones=["us-east-1a","us-east-1b","us-east-1c"]'
terraform -chdir="$QA/eks" apply eks.tfplan
CLUSTER_SG=$(aws eks describe-cluster --profile "$PROFILE" --region "$REGION" --name sumak-qa \
  --query 'cluster.resourcesVpcConfig.clusterSecurityGroupId' --output text)

# 5. bastion (observed counts; leave one EC2 slot for n8n)
RUNNING_EC2=$(aws ec2 describe-instances --profile "$PROFILE" --region "$REGION" \
  --filters Name=instance-state-name,Values=running --query 'length(Reservations[].Instances[])' --output text)
RUNNING_VCPU=$(aws ec2 describe-instances --profile "$PROFILE" --region "$REGION" \
  --filters Name=instance-state-name,Values=running --query 'Reservations[].Instances[].CpuOptions.[CoreCount,ThreadsPerCore]' --output json | jq '[.[]|.[0]*.[1]]|add // 0')
terraform -chdir="$QA/bastion" init -input=false -reconfigure
terraform -chdir="$QA/bastion" plan -input=false -out=bastion.tfplan \
  -var "existing_running_ec2_count=$RUNNING_EC2" -var "existing_running_vcpu_count=$RUNNING_VCPU"
terraform -chdir="$QA/bastion" apply bastion.tfplan
BASTION_SG=$(terraform -chdir="$QA/bastion" output -raw bastion_security_group_id)

# 6. admin-access
terraform -chdir="$QA/admin-access" init -input=false -reconfigure
terraform -chdir="$QA/admin-access" plan -input=false -out=admin-access.tfplan
terraform -chdir="$QA/admin-access" apply admin-access.tfplan

# 7. ecr
terraform -chdir="$QA/ecr" init -input=false -reconfigure
terraform -chdir="$QA/ecr" plan -input=false -out=ecr.tfplan
terraform -chdir="$QA/ecr" apply ecr.tfplan

# 8. ecr-platform
terraform -chdir="$QA/ecr-platform" init -input=false -reconfigure
terraform -chdir="$QA/ecr-platform" plan -input=false -out=ecr-platform.tfplan
terraform -chdir="$QA/ecr-platform" apply ecr-platform.tfplan

# 9. postgresql (private; EKS cluster SG for both owners; bastion admin SG)
terraform -chdir="$QA/postgresql" init -input=false -reconfigure
terraform -chdir="$QA/postgresql" plan -input=false -out=postgresql.tfplan \
  -var "vpc_id=$VPC" -var "private_data_subnet_ids=$DATA" \
  -var "identity_service_security_group_id=$CLUSTER_SG" \
  -var "config_service_security_group_id=$CLUSTER_SG" \
  -var "admin_security_group_id=$BASTION_SG"
terraform -chdir="$QA/postgresql" apply postgresql.tfplan

# then, per infra/evidence/SCRUM-156-163-dev-deploy.md (QA, synthetic data only):
#  SSM port-forward to the private endpoint; run scripts/dev/bootstrap_dev_database.sh with
#  SUMAK_ENV=qa SUMAK_ACCOUNT_ID=043043557437 SUMAK_PROFILE=sumak-qa; build+trivy-scan+push
#  images to 043043557437.dkr.ecr.$REGION.amazonaws.com/sumak/qa/<svc>; then
#  SUMAK_ENV=qa SUMAK_ACCOUNT_ID=043043557437 AWS_PROFILE=sumak-qa DB_HOST=<endpoint> \
#    scripts/dev/deploy_dev_service.sh identity|config <sha256-digest>
```

**No `apply` is run as part of SCRUM-157.** Ordered `plan` must be reviewed
before each `apply`. `network-boundaries` remote-state ordering requires step 2
applied before step 3. No `docs/` edits; no DEV state; no secrets committed.
