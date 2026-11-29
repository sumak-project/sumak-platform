# SCRUM-148 — exact-SHA DEV gate evidence

- Commit: `6589d78c8d1a61df514cb30ce0d8ecdd6db38669`
- Environment: DEV, AWS `632080579751`, `us-east-1`, EKS `sumak-dev`, namespace `sumak-dev`.
- Synthetic dataset: `synthetic-dev-health-v1`; no QA/PROD or Terraform actions.
- Deployed artifacts: identity-svc `sha256:457e1ead4cea8dd67d3b9165372b71707f6921e7ce7d61100ea6a57f9ae5b45c`; config-svc `sha256:dbd04d3333b44eb7f62808107ef0e41d15e88db6d39575893b0fd6c781036fa0`.
- Image scans: Trivy 0 HIGH/CRITICAL findings for both images. Both deployments and migrations completed; config webhook settings remained applied.

| Gate | Status | Command / observation | Evidence |
|---|---|---|---|
| Unit | PASS | `./gradlew :services:identity-svc:test :services:config-svc:test -x spotlessJava --no-daemon`; BUILD SUCCESSFUL. | `SCRUM-148-dev-unit-architecture-...log` |
| Architecture | PASS | `./gradlew :services:identity-svc:architectureBoundaryCheck -x spotlessJava --no-daemon`; BUILD SUCCESSFUL. | `SCRUM-148-dev-unit-architecture-...log` |
| Integration | PASS | Existing exact-SHA runner; PostgreSQL/Flyway and single-node Kafka Testcontainers suites succeeded for both services. | `SCRUM-148-dev-integration-...json` and service logs |
| Contract | PASS | Workflow deterministic checks and official GraphQL, Protobuf, AsyncAPI, OpenAPI compilation; 7 schema inputs passed. No contract paths changed at this SHA. The 162-row API mapping remains candidate/partial and is not claimed as certified equivalence. | `SCRUM-148-dev-contract-compilers-...json`, `SCRUM-148-dev-contract-validation-...log` |
| Security | PASS | Exact-SHA runner executed local Identity/Config security tests, live OIDC positive and altered-signature rejection, deployed ABAC allow/deny, and ZAP baseline against both services; all exit 0 under current reviewed ZAP rules. | `SCRUM-148-dev-runtime-security-...json` and `runtime-security-...log`; DAST outcomes are included in the sanitized runtime log |
| Load/stress | PASS | k6, 5 VUs, 30 s, synthetic DEV readiness target; configured p95/error thresholds met. Live `kubectl top pods -n sumak-dev` samples were captured during the run. No institutional capacity claim. | `SCRUM-148-dev-load-...json`, `.summary.json`, `.log`, `.resources.txt` |

The GitHub workflows were not triggered. The integration reusable/manual workflow is `.github/workflows/promotion-integration-gate.yml` (exact source SHA from `github.sha`; it needs no additional inputs). Runtime-security is `.github/workflows/promotion-runtime-security-gate.yml` (exact source SHA; no additional inputs). Load is `.github/workflows/promotion-load-stress-gate.yml` (required `target`: approved synthetic runtime health URL). Official contract compiler execution is part of `.github/workflows/pr-validation.yml` on PRs targeting `dev`; it uses PR head SHA and pinned compiler manifest. The applicable local checks and exact-SHA runner were executed instead.

Manual DEV-to-QA approval has not been requested or recorded. Evidence validation is run with `--defer-manual-approval`; it does not authorize promotion.
