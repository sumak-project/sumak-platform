# SCRUM-174 QA public hostname

Recorded 2026-11-30. Account: `sumak-qa` (`043043557437`, `us-east-1`).
Synthetic data only. Decision:
`architecture/decisions/ADR-0007-api-gateway-single-entry.md` (amendment).
PROD was not changed.

## Change and apply

| Step | Result |
| --- | --- |
| [PR #140](https://github.com/sumak-project/sumak-platform/pull/140), merged as `7c325cd` | PASS |
| `terraform apply` on `qa/alb` | 3 added |
| certbot dry run against the Let's Encrypt staging CA | PASS |
| Let's Encrypt certificate: issuer `YR2`, CN `alomotolenninqa1.distribuidauce.org`, expires 2027-02-28 | issued |
| Import into ACM as a **new** certificate; listener updated in place | 1 changed |
| `terraform plan` afterwards | no drift |

Re-importing over the provisional self-signed certificate failed with
"New certificate is missing one or more Key Usages", so the first switch needed a
new ARN. Procedure:
[QA ALB README](../accounts/sumak-qa/us-east-1/qa/alb/README.md#public-hostname).

## Runtime checks

From the operator network, TLS verification on.

| Request | Observed | Result |
| --- | --- | --- |
| `GET /health` | 200 | PASS |
| `GET /health/ready` | 200 | PASS |
| `GET /actuator/health` | 401 | PASS |
| `POST /graphql` without token | 401 | PASS |
| `POST /graphql` with a bad token | 401 | PASS |
| Token request for the `master` realm | 401 | PASS |
| `GET /admin/master/console/` | 401 | PASS |
| JNDI probe (WAF) | 403 | PASS |
| HTTP request | 301 | PASS |

## Acceptance criteria

| Criterion | State |
| --- | --- |
| Trusted TLS on the QA hostname | PASS (operator network) |
| Reachable from any network | **NOT_RUN**: no request from a network other than the operator's |
| HTTP redirects to HTTPS | PASS |
| Gateway deny cases and WAF probe | PASS (WAF rate limit not exercised) |

## Not run

- Access from another network.
- Renewal into the same ACM ARN (first due before 2027-02-28).
- WAF rate limit.
