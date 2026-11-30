# QA public entry

Public ALB with AWS WAF in front of the api-gateway HTTPS NodePort 30444
(module `infra/modules/alb`). Decision, controls and limits:
`architecture/decisions/ADR-0007-api-gateway-single-entry.md`.

Applied; see `infra/evidence/SCRUM-167-entry-alb-waf.md`.

## Inputs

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

## Apply

Verify the account with `aws sts get-caller-identity --profile sumak-qa`, then
`terraform init`, review `terraform plan` and apply only with approval.

The `sumak-qa-alb` security group of `network-boundaries` is not used by this
root. Deletion protection is on.
