# DEV public entry

Public ALB with AWS WAF in front of the api-gateway HTTPS NodePort 30443
(module `infra/modules/alb`). Decision, controls and limits:
`architecture/decisions/ADR-0007-api-gateway-single-entry.md`.

Applied; see `infra/evidence/SCRUM-167-entry-alb-waf.md`.

## Inputs

Certificate (SCRUM-286): `certificate_arn` is optional. With it empty (default) the
module generates a self-signed certificate and imports it into ACM, so an empty
account gets a working HTTPS listener; browsers warn about it. Supply a real ACM
certificate ARN to override (`operator.auto.tfvars` or `SUMAK_DEV_CERTIFICATE_ARN`
for the CLI); then no self-signed resources exist. The generated key lives in the
encrypted Terraform state, so use it only for non-trusted entry.

1. Certificate, imported outside Terraform state (the key stays in
   `~/.sumak/tls/dev/`):

   ```bash
   scripts/security/entry_certificate.sh csr dev <hostname>
   scripts/security/entry_certificate.sh import dev
   ```

2. Untracked `operator.auto.tfvars` in this directory:

   ```hcl
   certificate_arn        = "<ARN printed by the import>"
   operator_ingress_cidrs = ["<operator address>/32"]
   ```

   Without `operator_ingress_cidrs` only Cloudflare can connect.

The DEV certificate in use also lists the ALB DNS name as a second subject
alternative name, so the DEV Android APK can verify it without a DNS record.
`entry_certificate.sh csr` creates a single name: after rotating, or after the
ALB name changes, add both names again and rebuild the APK (SCRUM-177).

## Apply

Verify the account with `aws sts get-caller-identity --profile sumak-dev`, then
`terraform init`, review `terraform plan` and apply only with approval.

The `sumak-dev-alb` security group of `network-boundaries` is not used by this
root. Deletion protection is on.
