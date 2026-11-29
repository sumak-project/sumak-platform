# SCRUM-157 — QA Terraform S3 state backend

Bootstrap root creating **own QA state bucket**
`sumak-qa-tfstate-043043557437-us-east-1` in QA account `043043557437`
(`us-east-1`, `profile=sumak-qa`, `allowed_account_ids=["043043557437"]`).
Reuses `infra/modules/terraform-state-backend`. Mirrors DEV SCRUM-37 but QA-only.

- Private, **versioned**, **encrypted (AES256)** S3; `BucketOwnerEnforced`;
  `BlockPublicAcls`/`BlockPublicPolicy`/`IgnorePublicAcls`/`RestrictPublicBuckets`;
  `DenyInsecureTransport`; `prevent_destroy`. `use_lockfile=true` native locking.
- State key `us-east-1/qa/state-backend/terraform.tfstate`; **no DEV state bucket**;
  no cross-account. No `import` of a pre-existing DEV/QA bucket (QA bucket is
  created by this root; unlike DEV's adopted bucket).
- **No `apply` in SCRUM-157.** Local validation: `terraform init -backend=false`,
  `terraform fmt -check`, `terraform validate`. Ordered apply in `../README.md`.
- No secrets in this document; no DEV ARN.
