# QA public entry

Public ALB with AWS WAF in front of the api-gateway HTTPS NodePort 30444
(module `infra/modules/alb`). Decision, controls and limits:
`architecture/decisions/ADR-0007-api-gateway-single-entry.md`.

Applied; see `infra/evidence/SCRUM-167-entry-alb-waf.md`.

## Inputs

Certificate (SCRUM-286): `certificate_arn` is optional. With it empty (default) the
module generates a self-signed certificate and imports it into ACM, so an empty
account gets a working HTTPS listener; browsers warn about it. Supply a real ACM
certificate ARN to override (`operator.auto.tfvars` or `SUMAK_QA_CERTIFICATE_ARN`
for the CLI); then no self-signed resources exist. The generated key lives in the
encrypted Terraform state, so use it only for non-trusted entry.

1. Certificate, imported outside Terraform state (the key stays in
   `~/.sumak/tls/qa/`):

   ```bash
   scripts/security/entry_certificate.sh csr qa <hostname>
   scripts/security/entry_certificate.sh import qa
   ```

2. Untracked `operator.auto.tfvars` in this directory:

   ```hcl
   certificate_arn        = "<ARN printed by the import>"
   operator_ingress_cidrs = ["<operator address>/32"]
   ```

   Without `operator_ingress_cidrs` only Cloudflare can connect.

## Public hostname

This root sets `public_ingress = true` (ADR-0007 amendment): the hostname is a
DNS-only CNAME to the ALB. After applying, issue or renew the trusted
certificate (certbot required; `CERTBOT` selects the binary):

```bash
scripts/security/entry_certificate_acme.sh qa <hostname>
```

The first switch from the provisional self-signed certificate cannot reuse its
ARN (ACM: "New certificate is missing one or more Key Usages"), so the script's
import step fails. Then:

1. Move `~/.sumak/tls/qa/certificate-arn` aside.
2. Run `scripts/security/entry_certificate.sh import qa <issue dir>/certificate.pem <issue dir>/chain.pem`
   (`<issue dir>` is the new `~/.sumak/tls/qa/issue.*`).
3. Set the printed ARN as `certificate_arn` in `operator.auto.tfvars` and apply.

Later renewals run the script only: it re-imports into the ARN stored in
`certificate-arn` (renewal `NOT_RUN`).

## Apply

Verify the account with `aws sts get-caller-identity --profile sumak-qa`, then
`terraform init`, review `terraform plan` and apply only with approval.

The `sumak-qa-alb` security group of `network-boundaries` is not used by this
root. Deletion protection is on.
