# SCRUM-148 — DEV runtime execution evidence

- Source SHA: `162c1a463534ff1eca043664727c5555757d739c`
- Approved target: AWS account `632080579751`, `us-east-1`, EKS `sumak-dev`,
  namespace `sumak-dev`; synthetic demo users only.
- Scope: identity-svc and config-svc only. QA, PROD, Terraform apply, and new
  infrastructure were not used.

## Redeploy

| Service | Immutable DEV image digest | Observed deployment |
|---|---|---|
| identity-svc | `sha256:0654a591abc00f8df25bb013d7ffd2e12a8ada3b26cc363af658b5ee7adc6c11` | migration Job completed; 1/1 ready; `/health/ready` returned `UP` |
| config-svc | `sha256:7509bef45f9e44ce7427c0e897249702aeb854d4949c8ebf8c8178c1c74ac5f7` | migration Job completed; Flyway applied V2 notification terminal-reason migration; 1/1 ready; `/health/ready` returned `UP` |

`NOTIFY_WEBHOOK_URL` remained configured for config-svc. Values, credentials,
tokens, and private endpoints are not recorded here.

## Real runtime checks

| Component | Status | Observed result |
|---|---|---|
| Live OIDC federation | PASS | A synthetic Keycloak-issued token was accepted by deployed Identity gRPC; an altered-signature token was rejected as unauthenticated. |
| Deployed ABAC | PASS | A synthetic authorized Config read succeeded; the synthetic Works Administrator mutation was denied. |
| DAST | FAIL | OWASP ZAP baseline executed against both deployed HTTP endpoints and returned policy-blocking warnings (including cacheable 404 responses). No waiver was created. |
| Load/stress | BLOCKED_CAPACITY | Docker k6 executed 5 VUs for 30 seconds against the deployed Config readiness endpoint with zero request errors and p95 below 2 s. The Kubernetes Metrics API was unavailable, so no target resource observation was available. |

Machine-readable security evidence:
`SCRUM-148-dev-runtime-security-162c1a463534ff1eca043664727c5555757d739c.json`.

Load command, k6 output, workload, and summary:
`SCRUM-148-dev-load-162c1a463534ff1eca043664727c5555757d739c.*`.

DAST JSON/HTML reports:
`SCRUM-148-dev-dast-162c1a463534ff1eca043664727c5555757d739c/`.

## Promotion result

The security gate is **FAIL** because DAST produced policy-blocking findings.
The load/stress gate is **BLOCKED_CAPACITY** because resource metrics were not
available. Both states block DEV-to-QA promotion. This execution does not
assert PASS for the other four promotion gates; they require their own
exact-SHA evidence and the configured promotion validator.

## Human decisions still required

1. Remediate or explicitly classify the ZAP findings under the approved policy;
   no waiver was requested or created by this execution.
2. Restore approved Kubernetes resource metrics (or provide an approved
   equivalent observation) and rerun the exact same k6 workload.
3. After all six independently verified gates are PASS for this exact SHA,
   obtain the required human DEV-to-QA promotion approval.
