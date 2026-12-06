# ADR-0011: Identity events follow the AsyncAPI package

- **Record status:** `Accepted by delegation` (2026-12-06; least-risk options chosen under the sprint 2 unblock authority, open to user veto).
- **Jira:** SCRUM-227 (follow-up of the SCRUM-205 gap check)
- **Related:** ADR-0008 (OpenTelemetry), ADR-0010 (outbox)
- **Runtime evidence:** contract tests and Testcontainers ITs in `services/identity-svc` (`./gradlew :services:identity-svc:check`). Nothing is deployed; no consumer exists yet.

## Context

`IdentityLinked`, `RoleAssignmentChanged` and `AccountSuspended` were emitted in a flat, repository-local shape (`contracts/events/identity-v1.asyncapi.yaml`, frozen design) that differs from the executable package (`contracts/asyncapi/kafka.asyncapi.json`, `schemas/events/*`). The package is the cross-service contract (`AGENTS.md`, authority order), so consumers will be written against it. The three schemas and the Kafka channel file are copied verbatim into `services/identity-svc/src/test/resources/contracts/asyncapi/` (the package is not in the tree).

## Decisions

| Item | Decision | Reason / trade-off |
|---|---|---|
| Envelope | Fix. The outbox payload is now the contract envelope: `eventId`, `eventType`, `schemaVersion` (1), `producer` `identity-svc`, `aggregateType` `identity`, `aggregateRef`, `aggregateVersion` (string), `occurredAt`, `environment`, `audience` `restricted`, nested `payload`, optional `correlationId` (MDC, only when a uuid). `aggregateId` is gone. | Contract is `additionalProperties: false`. `schemaVersion` stays 1 because no consumer or deployed event exists; the wire shape change is recorded here, not hidden. The outbox column `aggregate_type` keeps `identity_account` (unique key unchanged, no migration). |
| Topic | Fix. All three facts go to `{environment}.sumak.identity.restricted.v1`. Environment comes from `SUMAK_ENVIRONMENT` (`LOCAL` -> `dev`, blank/`unknown` -> `dev` with a WARN, anything else but `dev\|qa\|prod` fails at startup). | One shared topic is what the contract defines; ordering per account is kept by the key. Consumers must filter by `eventType`. Falling back to `dev` is the least risky for local runs; PROD sets the variable. |
| `IdentityLinked.channel` | Map `STAFF` -> `ADMIN_WEB` in the event only; domain and DB keep `STAFF`. | The contract has no `STAFF`; every staff account signs in through the admin web today. Alternative (propose `STAFF` in the contract) is a cross-owner change and slower. Revisit when the desktop client can link accounts. |
| `affectedScopeRef` | Contract requires a uuid. Single affected scope whose reference is a uuid -> that uuid; `GLOBAL`, several scopes, or a non-uuid reference -> nil uuid `00000000-0000-0000-0000-000000000000` ("drop everything"). | Widening is safe for consumers (they invalidate more, never less). Cost: a non-uuid single scope loses precision. Proposed follow-up: make scope references uuids in the owning services or add a scope-type field to the contract. |
| `version` / `authorizationVersion` / `aggregateVersion` | Fix. Emitted as strings matching `^[1-9][0-9]{0,18}$`. | Contract rule; no precision loss for long values. |
| Kafka key | Unchanged: `accountRef`. | Matches the contract. `docs/11_Contratos/05_...` line 11 says `subjectRef`: **proposed doc correction to `accountRef` (not edited, `docs/` needs a user decision).** |
| Reactivation event | Not emitted. `pendiente`, owner: contract owner (user) with identity-svc. | The contract defines no reactivation fact and `AccountSuspended` carries an arbitrary `status`; inventing an event or reusing `AccountSuspended` with `ACTIVE` would mislead consumers (realtime-gateway, notification-svc). The security log keeps the record. |
| `traceparent` header | Keep it as a Kafka record header. Proposed doc addition: the contract may carry W3C `traceparent` as a header (not in the payload). | Required by ADR-0008 for end-to-end traces and invisible to the payload schema. If the owner refuses, removing it is one line in `KafkaEventPublisher.send`. |

## Consequences

- Logs and OpenTelemetry: the outbox append logs at DEBUG with `operation=identity.outbox.append` and no payload; the publish span and logs of `KafkaEventPublisher` are unchanged. No sensitive data enters the envelope (accountRef, status, versions only).
- Resilience: unchanged (outbox relay with lease, backoff, idempotent producer; ADR-0010).
- `contracts/events/identity-v1.asyncapi.yaml` stays as the historical v1 design note; the wire format is the package. Retiring it needs the Python design test updated and is left to a later ticket.
