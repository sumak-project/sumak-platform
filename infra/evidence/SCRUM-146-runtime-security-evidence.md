# SCRUM-146 runtime-security evidence

## Scope and result

This change adds a distinct, exact-SHA runtime-security evidence producer and
reusable CI workflow. It executes the implemented local synthetic Identity
authorization and OIDC behavior tests without treating static scanners as
runtime evidence.

**Overall security gate: `BLOCKED`.**

Local synthetic Identity checks executed successfully. Live institutional OIDC
federation and a deployed ABAC endpoint are `BLOCKED`; DAST is `NOT_RUN`
because no deployed target is available. These missing runtime components
prevent `PASS` and therefore block DEV-to-QA promotion.

## Validation context

- Base commit: `0640f2ddd406d64cfb73e49280d237dbc3c3ac79`
- Branch: `ci/SCRUM-146-runtime-security-gate`
- Environment: local Linux workspace, synthetic Identity test data
- AWS / QA / PROD: not used

## Commands and observed results

| Command | Result |
|---|---|
| `python3 -m unittest tests/test_runtime_security_evidence.py -v` | PASS — 7 focused fail-closed tests |
| `./gradlew :services:identity-svc:test --no-daemon --tests ec.gob.sumak.identity.security.AuthorizationDenialTest --tests ec.gob.sumak.identity.domain.OidcIdentityTest --tests ec.gob.sumak.identity.domain.RoleAssignmentTest` | PASS — selected local synthetic runtime behavior tests; Gradle build successful |
| `python3 scripts/ci/run_runtime_security_gate.py --root . --source-sha 0640f2ddd406d64cfb73e49280d237dbc3c3ac79 --evidence /tmp/opencode/runtime-security-evidence-0640f2ddd406d64cfb73e49280d237dbc3c3ac79.json` | Exit 1, expected `BLOCKED`; local component `PASS`, live OIDC/ABAC `BLOCKED`, DAST `NOT_RUN` |
| `python3 config/quality-gates/validate_promotion.py --policy-only` | PASS |
| `git diff --check` | PASS |

The workflow uploads the JSON and sanitized Gradle log under an artifact name
bound to the exact commit SHA, including when the aggregate gate fails closed.
Trivy, Gitleaks, Semgrep, and zizmor remain static scanning evidence and cannot
satisfy this runtime gate.

## Unblocking requirements

1. Provide an approved live DEV OIDC federation target and synthetic identity.
2. Deploy an ABAC-protected DEV endpoint and execute positive and negative
   synthetic authorization cases.
3. Provide an approved deployed DEV target for DAST and retain its report.
4. Re-run every component for the same exact source SHA. Missing, failed,
   skipped, cancelled, blocked, or `NOT_RUN` evidence remains blocking.

No ignored `docs/`, branch protection, QA/PROD deployment, IAM, or secret
configuration was changed.
