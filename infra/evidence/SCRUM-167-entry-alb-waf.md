# SCRUM-167 part 2: public entry (ALB and AWS WAF) in DEV and QA

Date: 2026-11-29 (local). Branch `feat/SCRUM-167-entry-alb-waf`, uncommitted
changes on `054e0a7`. Synthetic data only; no mutations. Decision and limits:
`architecture/decisions/ADR-0007-api-gateway-single-entry.md`. The provisional
certificate is self-signed for `<env>.sumak.test`.

## Applied

STS: DEV `632080579751`, QA `043043557437`. Each `alb` root: reviewed saved plan,
26 added, 0 changed, 0 destroyed; second plan `No changes`.

| Item | DEV | QA |
|---|---|---|
| ALB | `sumak-dev-1117037935.us-east-1.elb.amazonaws.com` | `sumak-qa-33591697.us-east-1.elb.amazonaws.com` |
| Zones | 1a, 1b, 1c | 1a, 1c, 1d |
| NodePort | 30443 | 30444 |
| Web ACL | `sumak-dev-entry` | `sumak-qa-entry` |

The ACM certificate was imported by `scripts/security/entry_certificate.sh`
(key in `~/.sumak/tls/<env>/`, not in the repository or Terraform state).
Operator ingress came from an untracked `operator.auto.tfvars`.

## Results

| Check | DEV | QA |
|---|---|---|
| ALB active, internet-facing, three zones | PASS | PASS |
| Three node targets healthy (HTTPS `/health/ready`) | PASS | PASS |
| ALB security group: 15 Cloudflare ranges and one operator /32, no `0.0.0.0/0` ingress; egress only to the node group on the NodePort | PASS | PASS |
| Web ACL associated, four rules | PASS | PASS |
| Verified TLS 1.3 with the provisional certificate; TLS 1.1 refused; port 80 closed | PASS | PASS |
| Token through the gateway, both demo users | PASS 200 | PASS 200 |
| GraphQL `myAdminIdentity`, `institutionalUsers`, `ageThresholds`, `configuration` | PASS (rule version 7) | PASS (rule version 3) |
| Works admin: reads `ageThresholds`; `institutionalUsers` `FORBIDDEN` | PASS | PASS |
| `featureAvailability` `INTERNAL` (not implemented); introspection refused | PASS | PASS |
| Anonymous and invalid token `POST /graphql` | PASS 401 | PASS 401 |
| 12 other method/path pairs, anonymous and with token | PASS 401 | PASS 401 |
| WAF blocks XSS probe (query and body), `jndi` probe header, body over 8 KB | PASS 403 from ALB | PASS 403 from ALB |
| Four documented mutation bodies sent anonymously pass the WAF (gateway 401) | PASS | PASS |
| CloudWatch `BlockedRequests` for both managed rule groups above zero | PASS | PASS |
| Verification script over the ALB | PASS 49/49 | PASS 49/49 |
| Same script over `kubectl port-forward svc/api-gateway` (no WAF checks) | PASS 43/43 | PASS 43/43 |
| QA Caddy NLB still answers (`/` 404); not modified | not applicable | PASS (1 target healthy, 2 unused) |

The verification used a temporary Python client (SNI and `Host`
`<env>.sumak.test`, connection to the ALB DNS name); it is not versioned. The
`curl --connect-to` command of `guides/postman.md` returned 200 in DEV.

Certificate script: import and re-import keep the ARN (DEV, QA). In DEV, before
attaching it, a re-import with another host name was accepted and then reverted.
Import of a CA-signed certificate with a chain: `NOT_RUN`.

## Local validation

| Check | Result |
|---|---|
| `python3 -m unittest discover -s tests` | PASS |
| `terraform fmt -check -recursive infra` | PASS |
| `terraform validate`, DEV, QA and PROD `alb` roots | PASS |
| `trivy config` 0.76.2, all severities, the three roots with the module | PASS, 0 findings (AWS-0053 ignored per resource, `WAIVED_WITH_ADR` pending reviewer `ldalomoto`) |

## NOT_RUN

- Cloudflare: CNAME, proxy, SSL Full (strict), Origin CA certificate.
- Authenticated Origin Pulls (code present, disabled, never planned enabled).
- Rate limit blocking, load, DAST, and CI on this change.
- Access from an address outside the allowed ranges.
- GraphQL mutations by an authenticated user; Postman interface.
- `round_robin` across more than one backend pod.
- WAF logging and ALB access logs (not configured).
- PROD: no plan or apply.
