# ADR-0010: SAGA, transactional outbox and idempotency baseline

- **Record status:** `Proposed` (2026-12-06, pending user confirmation).
- **Decision date:** 2026-12-06 (proposal)
- **Jira:** SCRUM-215 (this ADR)
- **Decision owner:** SUMAK platform architecture (project owner)
- **Related:** ADR-0003 (dependency resilience policy), ADR-0008 (OpenTelemetry), ADR-0009 (local DEV)
- **Runtime evidence:** none. Statements about code cite files in the repository; nothing here is deployed or load-tested. Runtime claims are `propuesto`, `pendiente` or `NOT_RUN`.

## Context

- 22 services own 19 PostgreSQL databases and 3 DynamoDB tables; there are no cross-owner SQL transactions or foreign keys (`AGENTS.md`, "Non-obvious constraints"). A flow that touches several services cannot use a distributed transaction.
- Kafka is the channel for facts and replay; it delivers at least once, so consumers see duplicates and redeliveries.
- The first cross-service flow is citizen onboarding: `identity-svc` -> `citizen-profile-svc` -> `notification-svc`.
- Part of this already exists in code (see "Where it is already applied"). The rules were implicit; this ADR makes them explicit and uniform.

## Decision

### 1. SAGA only for flows that cross services

- A SAGA is used only when one business outcome needs local transactions in two or more services. A flow inside one service uses a normal local transaction, never a SAGA.
- Each step is a local transaction in one service that also writes its outgoing event to that service's outbox in the same transaction.
- Default style is **choreography over Kafka**: each service reacts to events and emits the next one. Example for onboarding: `IdentityLinked` (identity) -> citizen-profile creates the profile -> a notification request follows.
- **Orchestration** (a coordinator service holding saga state) is allowed only when a flow has more than about 4 steps, branching, deadlines, or needs a single place to see its state. It requires its own ADR or an addendum here.

| Aspect | Choreography (default) | Orchestration |
|---|---|---|
| Coupling | Low; services know events, not each other | Coordinator knows every participant |
| Visibility of flow state | Spread over services; needs traces and `correlation_id` | One place |
| Failure handling | Each service owns its compensation | Coordinator drives compensation |
| Extra components | None beyond Kafka | A saga state store and coordinator to build and operate |
| Risk | Hard to follow as steps grow; cyclic events | Coordinator becomes a bottleneck and a coupling point |
| Fit now | 3-step flows at low volume | Revisit if flows grow |

### 2. Compensation rules

- Prefer forward recovery (retry, redelivery, dead-letter and manual replay) for steps that can eventually succeed.
- Compensate with a new business event or action (for example `ProfileCreationRejected` followed by an identity-side status change), never by deleting the prior fact or editing the log.
- Every compensating action is idempotent, commutative with a late duplicate of the original event, and audited through the business audit trail (technical logs do not replace it).
- Each saga documents its steps and compensations in its owning ticket before implementation. Vote casting and tally paths stay out of generic sagas: the urna and ballot stores remain isolated and use their own reviewed protocol.

### 3. Idempotency rules

- **Consumers (inbox):** every event consumer records `event_id` in a technical inbox table and applies the event effect in the **same local transaction**. A repeated `event_id` is a no-op. A repeated `event_id` with a different digest is a conflict: log `WARN` with `error_code`, do not apply, and route to dead-letter review.
- The inbox table is named `inbox_event` in new services (columns at least `event_id` UUID PK, `event_type`, `digest`, `received_at`). Existing tables keep their names until a ticket renames them (see below).
- **Commands (gRPC/GraphQL writes):** every state-changing operation carries an idempotency key; the service stores `(scope, operation, key, request digest, status, response)` and replays the stored response on a retry with the same digest. The same key with another digest is rejected.
- **Producers:** event ids are generated once, stored in the outbox, and reused on every publish attempt. Aggregate ids and versions in events allow consumers to ignore stale or out-of-order events.
- Time-to-live and cleanup of idempotency and inbox rows are explicit (expiry column plus a scheduled purge), so tables do not grow without bound.

### 4. Mandatory baseline for every service

Every service that changes state or publishes events MUST have:

1. A **transactional outbox** (`outbox_event`): the domain change and the event row commit together; a relay publishes to Kafka, marks rows published, retries with backoff, and logs/traces each attempt. Services never publish to Kafka directly from a request path.
2. An **inbox** (`inbox_event`) for every Kafka consumer.
3. An **idempotency store** for every state-changing command.
4. Logging and OpenTelemetry per `AGENTS.md`; `correlation_id` propagated through events (MDC and event headers). The urna keeps OpenTelemetry as a no-op and correlates only by `correlation_id`.
5. Tests for duplicate delivery, replay and same-key-different-digest.

Services that do not yet have these must add them in the ticket that introduces their first event or write operation.

### 5. Resilience for calls between services

- Synchronous calls between services use `libs/sumak-resilience` (circuit breaker, timeout, retry; see ADR-0003): `CircuitBreaker`, `TimeoutPolicy`, `RetryPolicy` composed by `ResiliencePipeline`.
- Every call declares `Idempotency` (`libs/sumak-resilience/src/main/java/ec/gob/sumak/resilience/Idempotency.java`). Retry is allowed only for `IDEMPOTENT` calls; `NON_IDEMPOTENT` calls never retry.
- Retries use bounded attempts with backoff and jitter; timeouts are set per operation and shorter than the caller's own deadline.
- A saga step must not rely on a synchronous call to the next participant; it emits an event.

## Where it is already applied

| Concern | Evidence in the repository |
|---|---|
| Outbox, identity | `services/identity-svc/src/main/java/ec/gob/sumak/identity/infrastructure/persistence/JdbcOutboxStore.java`, `.../persistence/JdbcIdentityEventOutbox.java`, `.../application/OutboxRelayService.java`, `.../infrastructure/messaging/KafkaEventPublisher.java`, table `outbox_event` in `services/identity-svc/src/main/resources/db/migration/V1__create_identity_schema.sql` |
| Command idempotency, identity | table `idempotency_record` hardened in `services/identity-svc/src/main/resources/db/migration/V2__strengthen_identity_idempotency.sql` (key `scope_key, operation, command_id`, digest check, `PENDING`/`COMPLETED`, expiry) |
| Outbox, config | `services/config-svc/src/main/java/ec/gob/sumak/config/adapter/out/PostgresOutboxStore.java`, `.../application/OutboxRelayService.java`, `.../adapter/out/KafkaEventPublisher.java`, `.../adapter/out/OutboxRelayConfiguration.java`, migration `services/config-svc/src/main/resources/db/migration/V1__create_config_schema.sql` |
| Inbox / event dedupe, citizen-profile | table `processed_event` (`event_id` PK, digest) in `services/citizen-profile-svc/src/main/resources/db/migration/V1__create_citizen_profile.sql`; use in `.../citizen/application/ApplyIdentityLinkedService.java`, port `.../application/port/ProcessedEventStore.java`, adapter `.../adapter/out/PostgresCitizenStore.java`, test `ApplyIdentityLinkedServiceTest.java` |
| Idempotent commands, notification | `idempotency_record` and unique `(recipient_ref, event_ref, message_type)` in `services/notification-svc/src/main/resources/db/migration/V1__create_notification_inbox.sql`; `.../application/RequestNotificationService.java` |
| Resilience library | `libs/sumak-resilience` (used by `services/citizen-profile-svc/build.gradle.kts` and `services/notification-svc/build.gradle.kts`) |

Gaps found (to be handled by follow-up tickets, not here):

- `citizen-profile-svc` names its inbox `processed_event`, not `inbox_event`; naming is to be aligned or documented as an accepted exception.
- `notification-svc` defers `outbox_event` and `inbox_event` (Kafka consumers) per its V1 migration comment.
- `citizen-profile-svc` and `config-svc` need a check against rule 3 (command idempotency) where they accept writes.
- No ArchUnit or test rule yet enforces "no direct Kafka publish outside the outbox relay".

## Options considered

| Option | Consistency | Complexity | Verdict |
|---|---|---|---|
| A. Distributed transactions (2PC) | Strong | High; not supported across the chosen stores | Rejected |
| B. Choreographed SAGA with outbox/inbox (**selected**) | Eventual | Medium; rules are uniform | Selected |
| C. Orchestrated SAGA for every flow | Eventual | Higher; coordinator to build and run | Rejected as default; allowed case by case |
| D. Direct publish to Kafka after commit (no outbox) | Loses events on crash | Low | Rejected |

## Challenge and trade-offs

- Eventual consistency: a citizen may briefly exist in identity without a profile; read paths and UX must tolerate it.
- Outbox and inbox add tables, relay jobs and purge jobs per service, and a small write cost; accepted for correctness under at-least-once delivery.
- Choreography makes the whole flow harder to see; mitigated by `correlation_id` and OpenTelemetry traces (ADR-0008).
- A uniform baseline costs effort in services with few writes; the rule applies once a service emits events or accepts writes.
- `docs/11_Contratos/` mentions the technical inbox per event but the data dictionary has no inbox table; a docs update is proposed after the user accepts this ADR (docs are not edited here).

## Consequences

- Follow-up tickets (not part of SCRUM-215): implement and test the onboarding saga end to end (`IdentityLinked` -> profile -> notification request), add the notification inbox/outbox, align inbox naming, add the ArchUnit rule for outbox-only publishing, and add DLQ and replay runbooks.
- `AGENTS.md` carries a short rule referencing this ADR.
- No code, infrastructure or `docs/` change is made by this ADR.
