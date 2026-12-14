# ADR-0016: Replicate reference data by events instead of synchronous calls on the request path

- **Record status:** `Proposed` (2026-12-07). Not approved. No contract is changed until the user approves and a contract ticket exists.
- **Decision date:** 2026-12-07 (proposal)
- **Jira:** SCRUM-232 (https://sumak-project.atlassian.net/browse/SCRUM-232); follow-ups listed in `architecture/architecture-overview.md` section 8
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0010 (saga, outbox, inbox), ADR-0013 (account topology), ADR-0014 (service granularity), ADR-0003 (resilience policy)
- **Runtime evidence:** none. Contracts are proposals; nothing is implemented.

## Context

- The documented inter-service gRPC calls (`docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md` L337 to L361) place synchronous dependencies on the request path:
  - `registry.CheckEligibility` is called by identity, vote-eligibility and incident.
  - `config.GetEffectiveRule` is called by identity, registry, budget, vote-eligibility and incident.
  - `geo.ValidateLocation` is called by registry, citizen-profile, vote-eligibility, incident and works.
  - `media.ValidateMediaReference` is called by incident, works, report and registry.
  - budget's published program reference is called by works and vote-eligibility; budget `ValidateBudgetLine`, `ReserveFunds`, `ReleaseFunds` and `ApplyApprovedExecution` are called by works and incident.
  - incident alone makes 8 outbound methods to 5 services in one request (registering an incident validates geo, media, eligibility, configuration and budget before its transaction, `docs/04_Arquitectura/01_Vistas_y_patrones.md` L30).
- Consequences: availability multiplies (the request fails if any dependency fails), latency adds up, and across accounts every hop uses a bridge that is not yet proven (ADR-0013).
- The documentation already publishes the facts that make replicas possible (`docs/11_Contratos/01_Comunicacion_y_eventos.md` L28 to L74): `ParameterChanged`, `TerritoryVersionPublished`, `EligibilityStatusChanged`, `BudgetPublished`, `MediaUploaded`. It also states that a service transaction never wraps a remote call (`01_Vistas_y_patrones.md` L30).
- The communication analysis (2026-12-07) found the tightest triangle to be budget, works and incident (saga `FundsReserved`, `FundsRejected`, `FundsReleased`, `MaintenanceRepairRequested`, `PaymentVoucherRegistered`).

## Proposal

1. **Keep synchronous inside one account and one bounded context**, in particular the budget, works, incident saga: they live together in `civic` (ADR-0013) and keep their local calls and events (ADR-0010).
2. **Replace cross-domain synchronous reference calls by local read copies fed by events:**

   | Data needed | Today | Proposal |
   |---|---|---|
   | Effective configuration rules | `config.GetEffectiveRule` per request | Local cache, invalidated and refreshed by `ParameterChanged` (name conflict with `ConfigurationRulePublished` stays open, see Open conflicts) |
   | Territory validity (point in perimeter) | `geo.ValidateLocation` per request | Local copy of the published territory version (versioned polygons) with PostGIS, updated by `TerritoryVersionPublished` |
   | Reporter eligibility | `registry.CheckEligibility` | Local eligibility status updated by `EligibilityStatusChanged`, or a verified claim carried in the token; fail closed when the status is unknown or stale |
   | Media reference validity | `media.ValidateMediaReference` | Validate asynchronously from `MediaUploaded`; the request accepts a reference and a later event confirms or rejects it |
   | Published budget program reference (works, vote-eligibility) | budget published reference via gRPC | Local copy updated by `BudgetPublished` |
3. **Remaining synchronous cross-account calls (accepted exceptions):** BFFs to domain services; `vote-eligibility-svc` to `vote-ballot-svc` for installing and sealing ballot sets (rare, not per vote).
4. **Replica rules:** replicas are versioned and carry the stamp of the source version; they hold no data the consumer is not allowed to see; events are thin (identifiers, versions, sanitized fields) and never carry personal data, ballots, photos or exact GPS.

## Options considered

| Option | Verdict |
|---|---|
| A. Keep synchronous calls as documented | Simple and always fresh; fails the availability and latency goals and is fragile across accounts |
| B. Event-fed local copies (**proposed**) | Autonomy and resilience; costs eventual consistency, duplicated reference data and replay logic |
| C. Merge the reference services into the callers | Rejected: breaks service ownership of data (no cross-owner SQL or shared domain DTOs; AGENTS.md) |

## Challenge and trade-offs

- **Stale reference data:** a user may act on an old rule, polygon or eligibility status for a short window. Mitigation: version stamps, bounded staleness measured by the freshness metric, fail closed for security-relevant data (eligibility), and replay on startup.
- **Cost:** each replica needs a projection consumer, an inbox, a bootstrap snapshot and a rebuild path (the same machinery as ADR-0014).
- **Contract changes:** the event payloads must carry enough reference data for replicas, which conflicts with the thin-event rule unless events are versioned reference snapshots. This needs a contract ticket and the contract-package process in `AGENTS.md` ("Contract package verification"); generated contracts are never hand-edited.
- **Open contract conflicts to resolve first:** `ParameterChanged` (`docs/11_Contratos/01_Comunicacion_y_eventos.md`) versus `ConfigurationRulePublished` (`05_Matriz_de_eventos_consumidores_y_reintentos.md`); `FieldProgressProposed` appears only in the matrix (L22); the consumer lists differ between the two documents.
- If the user rejects this proposal, the five-plus-five topology still works but puts every reference call across a bridge, which raises the risk of the PoC (ADR-0013).

## Consequences if approved

- New contract tickets: versioned reference events, local-copy projection, fail-closed policy, tests for stale and missing data.
- `docs/11_Contratos/02_Operaciones_GraphQL_gRPC.md` L337 to L361 would be revised (reference calls removed from the request path) only after approval.

## Evidence and validation

- Sources: see Context. No tests exist (`NOT_RUN`).
