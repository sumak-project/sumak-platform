# ADR-0019: One API gateway; keep the Spring gateway now, migrate to Amazon API Gateway later

- **Record status:** `RECORDED`
- **Decision date:** 2026-12-10
- **Jira:** SCRUM-276
- **Decision owner:** project owner
- **Implementation:** migration `pendiente`

## Context

The instructor recommends AWS managed services and a single API gateway: running
our own gateway and Amazon API Gateway together would be redundant.

## Decision

1. The Spring `api-gateway`, behind the ALB and AWS WAF, stays as the only API
   gateway for the current delivery. Amazon API Gateway is not added in front.
2. Later, Amazon API Gateway replaces it (SCRUM-276), after a proof of concept.

## Why the Spring gateway was chosen

- RTO-NET-03 asks for a logical gateway and requires an ADR with cost and
  capability analysis before adopting Amazon API Gateway.
- It runs the same on a laptop, in CI and in AWS, so end-to-end and load tests
  pass through the real entry without an AWS account. Learner Lab accounts are
  temporary and get rebuilt.
- Route allowlist, token validation, sanitized errors, login notification, admin
  web hosting and telemetry are versioned code with unit tests.
- ADR-0001 and ADR-0007 did not adopt the managed service: no evidence supported
  a migration at that time.

## Known limits

- We patch, scale and operate it; one replica per environment, so not highly
  available.
- No formal cost comparison or proof of concept of Amazon API Gateway was run
  before the original choice.

## Migration conditions

The proof of concept must show, in a Learner Lab: private integration to the load
balancer, WAF protection, and validation of Keycloak tokens. Admin web hosting
and the login notification need a new home. If it fails, this ADR is revisited.
