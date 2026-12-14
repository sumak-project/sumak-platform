# SCRUM-119 Sprint 1 implementation limits and unresolved blockers

Register as of 2026-11-30, source `dev` at `f4ba9ad`. Compiled from tracked
records, GitHub and Jira; no runtime check was executed for this register. It
resolves nothing and approves nothing. The DEV acceptance decision belongs to
[SCRUM-120](https://sumak-project.atlassian.net/browse/SCRUM-120).

PROD is an **academic simulation** on AWS Learner Lab with synthetic data.
Nothing here claims institutional capacity, legal or fiscal compliance,
real-vote readiness, AWS availability, WCAG compliance or RPO/RTO. Requirements
v2.5 were received.

**Implemented** means delivered or applied. **Tested** gives the observed
result and its limit. **State** is the status of what remains open: `NOT_RUN`,
`BLOCKED`, `FAIL`, `PENDING` or `WAIVED_WITH_ADR`.

## Environment state

| ID | Scope | Implemented | Tested | State | Owner | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| E1 | DEV services | Identity `e48a2fb` digest `79bef572...d91c`; Config digest `b2076a73...898e` | End-to-end 105 PASS, 0 FAIL | 1 BLOCKED, 1 NOT_RUN | `ldalomoto` | [SCRUM-170](SCRUM-170-dev-verification.md) |
| E2 | QA services | `f2e48e1` digests of Identity and Config | Health and Helm rollback PASS; end-to-end 105 PASS, 2 FAIL | FAIL: foreign-token status; the fix is NOT_RUN in QA | `ldalomoto` | [SCRUM-121](SCRUM-121-qa-health-rollback.md), [SCRUM-76](SCRUM-76-e2e-suite.md) |
| E3 | PROD (academic simulation) | Infrastructure, entry ALB, node group 3/3, databases bootstrapped | Read-only checks and database connections only | NOT_RUN: platform, service and gateway deployment, health, load, rollback | `JuanGuevara90` | [PROD infrastructure](prod-infrastructure.md), [SCRUM-158](SCRUM-158-prod-infra.md) |

## Unexecuted gates, waivers and authorizations

| ID | Scope | Implemented | Tested | State | Owner | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| G1 | Six gates on current `dev` | Gate policy and validator | All six PASS recorded only for `f2e48e1`; later revisions have partial checks | NOT_RUN for an exact-SHA six-gate record after `f2e48e1` | `ldalomoto` | [`f2e48e1` record](SCRUM-148-dev-promotion-evidence-f2e48e184d59eba6a1073421d363128754202523.json) |
| G2 | Earlier gate attempt `162c1a4` | Runners | DAST FAIL; load without resource metrics | FAIL and BLOCKED, historical | `ldalomoto` | [Execution record](SCRUM-148-dev-runtime-execution-162c1a463534ff1eca043664727c5555757d739c.md) |
| G3 | Load and stress | k6 gate, 5 users, 30 s, Config readiness endpoint | PASS for `f2e48e1` within those limits | NOT_RUN: business operations, Identity load, stress; [SCRUM-147](https://sumak-project.atlassian.net/browse/SCRUM-147) open | `ldalomoto` | [Workload](SCRUM-148-dev-load-f2e48e184d59eba6a1073421d363128754202523.js) |
| G4 | QA gates outside promotion | Direct deployment of gateway and BFF to QA, without the promotion pull request | Login checks only | NOT_RUN gates; no waiver recorded; accept or revert is PENDING | `ldalomoto` | [SCRUM-169 record](../../integration/n8n/DEPLOY_DEV.md), [SCRUM-167 deploy](SCRUM-167-gateway-deploy.md) |
| G5 | Trivy AWS-0053, public entry balancer | Per-resource ignore | `trivy config` PASS with the ignore | WAIVED_WITH_ADR in ADR-0007; reviewer acceptance PENDING | `ldalomoto` | [ADR-0007](../../architecture/decisions/ADR-0007-api-gateway-single-entry.md) |
| G6 | Trivy AVD-AWS-0104, n8n host egress | TCP 443 to any address | Unsigned request still rejected | Temporary exception approved by the project owner; reviewer confirmation PENDING | `ldalomoto` | [n8n deployment](../../integration/n8n/DEPLOY_DEV.md) |
| G7 | QA and DEV isolation | Separate accounts, state, secrets, databases, networks | Read-only checks PARTIAL | BLOCKED: RAM shares and cluster access entries; reviewer acceptance PENDING | `ldalomoto` | [SCRUM-126](SCRUM-126-qa-dev-isolation.md) |
| G8 | Branch protection | `qa` requires the gate and approval checks; `prod` has no required status check and no required review count | Read through the GitHub API on 2026-11-30 | PENDING: [SCRUM-160](https://sumak-project.atlassian.net/browse/SCRUM-160), [SCRUM-59](https://sumak-project.atlassian.net/browse/SCRUM-59) (no `qa` to `prod` workflow) | `ldalomoto` | [Workflows](../../.github/workflows) |
| G9 | PROD promotion | Environment `prod-promotion-approval` exists, unused | None | NOT_RUN; approval not requested; user validation of DEV and QA comes first | `JuanGuevara90` | [SCRUM-116](https://sumak-project.atlassian.net/browse/SCRUM-116) |
| G10 | GitHub DEV deployment workflow | Workflow tracked | Run for `e48a2fb` cancelled; no in-VPC runner, DEV deployed from a workstation | NOT_RUN | `ldalomoto` | [Run 46388678491](https://github.com/sumak-project/sumak-platform/actions/runs/46388678491) |

## Functional limits

| ID | Scope | Implemented | Tested | State | Owner | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| F1 | Identity subject linking | Fail-closed `UnavailableStaffDirectory` | Successful link and replay not executed | BLOCKED: no staff directory | `ldalomoto` | [SCRUM-170](SCRUM-170-dev-verification.md) |
| F2 | Reduced Telegram flow (scoped exception) | Signed webhook to a team-owned test chat; DEV configuration and login notifications | Local stub 35 PASS; DEV delivery `SENT` | DEFERRED: notification service, consent and opt-out, callbacks, dead-letter queue, `IncidentStatusChanged` | `ldalomoto` | [Exception](../../integration/n8n/README.md) |
| F3 | QA Telegram | QA workflow on the shared non-production host (isolation exception) | Request accepted, delivery `FAILED` | PENDING: QA Telegram values; [SCRUM-154](https://sumak-project.atlassian.net/browse/SCRUM-154) open | `ldalomoto` | [n8n deployment](../../integration/n8n/DEPLOY_DEV.md) |
| F4 | PROD n8n | Host provisioned, service inactive | None | NOT_RUN: activation, secrets, delivery, rollback | `JuanGuevara90` | [SCRUM-155](https://sumak-project.atlassian.net/browse/SCRUM-155) |
| F5 | n8n failure modes | Bounded retry in the sender | DEV n8n outage recorded `UNKNOWN`; 100-request local-scale load | NOT_RUN in AWS: Telegram outage, rate limit, distinct-delivery load; no database backup | `ldalomoto` | [n8n deployment](../../integration/n8n/DEPLOY_DEV.md) |
| F6 | Contract package | Tracked sources and pinned compilers | Seven schema inputs compiled for `f2e48e1` | BLOCKED: original archive and `COMPILADORES.md` absent; 162-route mapping candidate and partial | `ldalomoto` | [Contracts README](../../contracts/executable/README.md) |

## Network, TLS and platform limits

| ID | Scope | Implemented | Tested | State | Owner | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| N1 | DNS and TLS | ALB per environment; PROD certificate provisional and self-signed | HTTPS reached from allowed addresses only | PENDING instructor: CNAME, Full (strict), Origin CA certificate, origin pulls; NOT_RUN | `ldalomoto`, instructor | [ADR-0007](../../architecture/decisions/ADR-0007-api-gateway-single-entry.md), [SCRUM-167](SCRUM-167-entry-alb-waf.md) |
| N2 | Older QA public path (Caddy and NLB) | Still recorded as present; bypasses WAF and gateway | Not rechecked | PENDING decommission | `ldalomoto` | [SCRUM-136](SCRUM-136-qa-public-ingress.md), [ADR-0007](../../architecture/decisions/ADR-0007-api-gateway-single-entry.md) |
| N3 | Vulnerability in the QA ingress image | None | `trivy image`: 1 HIGH in `go-jose/v3` | No fix available; unresolved | `ldalomoto` | [SCRUM-136](SCRUM-136-qa-public-ingress.md) |
| N4 | Service hardening | Gateway validation and BFF limits | See ADR | Deferred: service mTLS; unverified: load balancing across replicas; no application NetworkPolicy; one gateway replica | `ldalomoto` | [ADR-0007](../../architecture/decisions/ADR-0007-api-gateway-single-entry.md), [SCRUM-126](SCRUM-126-qa-dev-isolation.md) |
| N5 | Learner Lab quotas and sessions | Capacity bounded to lab limits | Selected quota reads; others denied | BLOCKED: `GetServiceQuota` for selected services; lab sessions expire and revoke, GitHub DEV credentials need manual refresh | `ldalomoto` | [SCRUM-30](SCRUM-30-learner-lab-validation.md), [PROD infrastructure](prod-infrastructure.md) |
| N6 | PROD node group | 3/3 after scaling to zero and back | `eks` plan without changes | Cause of the earlier launch failure unknown | `ldalomoto` | [PROD infrastructure](prod-infrastructure.md) |
| N7 | Evidence exposure and duties | Public repository | Observed in the isolation review | PENDING acceptance: evidence is world-readable; one lab operator for all accounts | `ldalomoto` | [SCRUM-126](SCRUM-126-qa-dev-isolation.md) |

## Maintenance

Update this register when a later stage is reached or an entry changes state.
Records dated earlier than this one can describe a state since replaced; for
example, SCRUM-126 reports `qa` as unprotected, which G8 supersedes.
