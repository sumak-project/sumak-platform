# DEV n8n connectivity

DEV's private path targets its dedicated dev-integration n8n host, not a
shared DEV/QA runtime (ADR-0021). This existing root is DEV-only; its use or
reapplication after host replacement is **NOT_RUN** for SCRUM-291.

Private path from the DEV application subnets (account `632080579751`) to the DEV
n8n webhook (account `772355916718`). The application subnets have no internet
egress.

- VPC peering between the DEV VPC and the n8n default VPC.
- Routes: only the n8n private address (`/32`) from each application subnet, and
  the three application CIDRs back.
- Route 53 private zone for the webhook host name, so `config-svc` keeps the
  public URL and verifies the public certificate.

No NAT gateway, public endpoint or IAM change. No hourly peering charge; the
private zone is billed monthly.

```bash
terraform init && terraform plan
```

Both profiles (`sumak-dev`, `sumak-dev-integration`) are required. Apply again
after replacing the n8n instance, because its private address changes. Remove
with `terraform destroy`.

## Evidence (2026-11-29, synthetic data)

- Apply: 10 resources added; the following plan showed no changes.
- Trivy config scan, HIGH/CRITICAL: 0 findings.
- `config-svc` delivery recorded `SENT`; see
  [the n8n deployment notes](../../../../../../../integration/n8n/DEPLOY_DEV.md).
