# PROD public entry

Public ALB with AWS WAF in front of the api-gateway HTTPS NodePort 30445
(module `infra/modules/alb`). Decision, controls and limits:
`architecture/decisions/ADR-0007-api-gateway-single-entry.md`.

Applied on 2026-11-30 with a **provisional self-signed** certificate
(`prod.sumak.test`). No api-gateway is deployed, so targets are unhealthy.
Evidence: `infra/evidence/prod-infrastructure.md`. Replace the certificate with a
signed one before real use.

## Inputs

Certificate (SCRUM-286): `certificate_arn` is optional. With it empty (default) the
module generates a self-signed certificate and imports it into ACM, so an empty
account gets a working HTTPS listener; browsers warn about it. Supply a real ACM
certificate ARN to override (`operator.auto.tfvars` or `SUMAK_PROD_CERTIFICATE_ARN`
for the CLI); then no self-signed resources exist. The generated key lives in the
encrypted Terraform state, so use it only for non-trusted entry.

1. Certificate, imported outside Terraform state (the key stays in
   `~/.sumak/tls/prod/`):

   ```bash
   scripts/security/entry_certificate.sh csr prod <hostname>
   scripts/security/entry_certificate.sh import prod
   ```

2. Untracked `operator.auto.tfvars` in this directory:

   ```hcl
   certificate_arn        = "<ARN printed by the import>"
   operator_ingress_cidrs = ["<operator address>/32"]
   ```

   Without `operator_ingress_cidrs` only Cloudflare can connect.

## Apply

Verify the account with `aws sts get-caller-identity --profile sumak-prod-core`, then
`terraform init`, review `terraform plan` and apply only with approval.

The `sumak-prod-alb` security group of `network-boundaries` is not used by this
root. Deletion protection is on.
