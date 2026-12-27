# ADR-0024: Binding engineering standards: TDD, SOLID, ports and adapters, and the cross-service patterns

- **Record status:** `Accepted` by direct user instruction on 2026-12-26 ("always apply the design patterns; TDD must now be applied"). The detailed pattern ADRs keep their own status (see table); this ADR makes the principles binding for all new and touched code.
- **Decision date:** 2026-12-26
- **Jira:** SCRUM-354 (https://sumak-project.atlassian.net/browse/SCRUM-354)
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0003 (resilience), ADR-0004 (hub-and-spoke, deferred), ADR-0008 (OpenTelemetry), ADR-0010 (saga, outbox, inbox, idempotency), ADR-0012, ADR-0014 (CQRS), ADR-0016 (reference data), ADR-0017 (runtime standards), ADR-0019 (single gateway), `AGENTS.md`

## Context

The patterns existed only as scattered ADRs, several still `Proposed`, and TDD had been proposed but never written down. The code audit of 2026-12-26 (read-only, no builds run) found 7 of 19 services with code, hexagonal and SOLID ArchUnit rules and an outbox in all 7, but uneven inbox, idempotency, CQRS and resilience coverage (table below). Unwritten rules get lost between sessions.

## Decision

Every ticket, by every agent and person, applies the following. A deviation is stated in the PR with its reason; silence is not allowed.

1. **TDD (red, green, refactor).** The failing test is written and run first; the PR records the red evidence (failure count or message) and then the green run. Where a test genuinely does not apply (pure documentation, a one-line configuration), the PR says so. Tests never replace the existing gates.
2. **SOLID and hexagonal architecture.** Domain has no framework imports; ports are small interfaces owned by the domain or application layer; adapters implement them; dependencies are injected; no static singletons. Enforced by the ArchUnit rules already in every service (`Hexagonal`, `Solid`, `Observability`, `Logging`).
3. **Outbox, inbox and idempotency (ADR-0010).** Any service that changes state and emits events uses the transactional outbox; any consumer deduplicates by `event_id` in the same transaction using the shared `libs/sumak-messaging` inbox; every write command carries an idempotency key stored with the command.
4. **CQRS (ADR-0014).** Commands and queries are separate types; each service with writes has a `CqrsSeparationTest`.
5. **Resilience (ADR-0003).** Every outbound call to another service or external provider goes through `libs/sumak-resilience` (timeout, circuit breaker, retry only for idempotent operations). New direct calls without it are rejected in review.
6. **Saga and reference data (ADR-0010, ADR-0016).** Applied when a flow crosses services; choreography first, idempotent compensations; replicate reference data instead of synchronous lookups. Not built speculatively.
7. **Gateway and hub-and-spoke.** One API gateway (ADR-0019). Hub-and-spoke (ADR-0004) stays deferred until it demonstrably serves the project.
8. **Configuration and observability.** All configuration injected by environment (no hardcoded per-environment values; local, QA and PROD differ only by variables); logging and OpenTelemetry as in `AGENTS.md`.
9. **Say where each pattern is applied.** The PR template has a "Patterns applied" section naming each pattern used and where; a known gap is recorded, not hidden.

## Known gaps at 2026-12-26 (audit, to be ticketed)

| Gap | Evidence |
|---|---|
| Resilience applied in 3 modules only | Missing on identity and config outbound calls, notification FCM/Keycloak/Telegram gateways |
| CQRS rule tested only in incident and works | The other services have query services without the rule |
| Inbox inconsistent | config and identity have an unused table; citizen and notification use their own tables instead of the shared one |
| Idempotency only per service | none at gateway or BFF; geo has none |
| Saga and reference replication | no code; ADR-0010 and ADR-0016 still `Proposed` |
| 12 of 19 services empty | patterns documented only |

## Trade-offs

- TDD and the extra evidence add effort per ticket; accepted because the product is defended before the instructor and consistency matters more than speed.
- Enforcing every pattern everywhere now would delay delivery; the table above is closed ticket by ticket, not in one change.
- Patterns still `Proposed` in their own ADRs bind only as far as this ADR states; approving them is a separate decision.

## Validation

`python3 -m unittest tests.test_engineering_standards` checks that `AGENTS.md` and the PR template carry the rules. The Java-side enforcement is the existing ArchUnit suites.
