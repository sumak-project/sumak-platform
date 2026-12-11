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

## Why the Spring gateway stays for now

- It is the same code in every environment; only injected variables change.
- It can be run and tested on a laptop and in CI without any AWS account, so
  end-to-end and load tests pass through it before promotion. Learner Lab
  accounts are temporary and get rebuilt. The ALB and WAF are not covered by
  these tests.
- Its behavior is versioned code with unit tests, and it already works.

## Known limits

- We patch, scale and operate it; one replica per environment, so not highly
  available.
- No cost or capability analysis of Amazon API Gateway was done before the
  original choice. It should have been; the proof of concept closes that gap.

## Migration conditions

The proof of concept must show, in a Learner Lab: private integration to the load
balancer, WAF protection, and validation of Keycloak tokens. Admin web hosting
and the login notification need a new home. If it fails, this ADR is revisited.
