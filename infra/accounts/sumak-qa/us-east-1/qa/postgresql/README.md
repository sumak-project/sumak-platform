# SCRUM-157 — QA private PostgreSQL (identity-config)

Private, encrypted, TLS-forced PostgreSQL 16 `rds-core-qa` in `us-east-1`
(QA account `043043557437`) for `identity-svc` (`sumak_identity`) and
`config-svc` (`sumak_config`). Reuses `infra/modules/private-postgresql-capacity`.
Mirrors the working DEV `postgresql` root.

- **Not publicly accessible**; no DEV data/secret/network; QA-only secrets
  `rds-core-qa/*` created empty and populated via `scripts/dev/bootstrap_dev_database.sh`
  with `SUMAK_ENV=qa SUMAK_ACCOUNT_ID=043043557437 SUMAK_PROFILE=sumak-qa`.
- **Learner Lab RDS at most `medium`.** `db.t3.medium` (`db.t3.micro|small|medium`),
  ≤100 GB gp2, no Enhanced Monitoring, no Multi-AZ public access, `rds.force_ssl=1`,
  `storage_encrypted`, `manage_master_user_password`, `deletion_protection`,
  `skip_final_snapshot=false`. Private data subnets; SG allows 5432 only from
  the identity/config EKS cluster security group + private SSM bastion admin SG.
- `bootstrap.sql` (environment-agnostic) creates `identity_owner`/`identity_migration`/
  `identity_runtime`, `config_owner`/`config_migration`/`config_runtime`,
  `sumak_identity`, `sumak_config`; runtime has no schema `CREATE`, not member
  of owner; `verify-full` + `sslmode=require`.
- QA backend `s3://sumak-qa-tfstate-043043557437-us-east-1/us-east-1/qa/postgresql/terraform.tfstate`,
  `encrypt=true`, `use_lockfile=true`, `profile=sumak-qa`. No `apply` in SCRUM-157.
