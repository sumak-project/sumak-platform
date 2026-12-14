# Citizen Profile Service

## Purpose and ownership

`citizen-profile-svc` (bounded context CIT, domain D2) owns the citizen profile keyed by the opaque
account reference issued by identity-svc, in its own PostgreSQL database `sumak_citizen`. It stores no
cedula and no contact data. Authoritative sources: `docs/03_Microservicios/01_Catalogo.md`,
`docs/10_Datos/citizen-profile-svc.md`, `docs/11_Contratos/01` (IdentityLinked, inbox rules) and
`docs/11_Contratos/02` (gRPC operations). `docs/` is a local read-only source and is not in Git.

## Scope delivered (SCRUM-203, first slice)

| Area | Delivered |
|---|---|
| Domain | `CitizenProfile` aggregate, status PENDING to ACTIVE to SUSPENDED, watermark `identity_version` |
| Persistence | Flyway `V1`: `citizen_profile`, technical inbox `processed_event` |
| Consumer logic | `ApplyIdentityLinkedService`: inbox + effect in one transaction, duplicate, integrity error, version gap |
| gRPC read | `sumak.citizen.v1.CitizenProfileService/MyProfile` (`contracts/protobuf/citizen/v1`) |
| Resilience | Read path: retry (idempotent only), circuit breaker, per-attempt timeout via `sumak-resilience` |
| Observability | `sumak-logging` JSON logs (4 levels), `sumak-observability` OTLP spans, no vendor SDK |

## UpdateMyProfile (SCRUM-221, slice 1)

`sumak.citizen.v1.CitizenProfileService/UpdateMyProfile` lets the holder change `parish_ref` and `language`
(`es`, `en`, `qu`). `UpdateMyProfileService` runs one local transaction: lock the profile row, replay or reject by
`idempotency_record` (Flyway V3, key `scope_key + operation + command_id`), refuse a stale `expected_version`, update the
profile, append `CitizenProfileUpdated` (field codes only) to the outbox. A write is never retried by a policy; the caller
repeats the same `command_id` and receives the stored result. `MyProfileResponse` gained `parish_ref` (additive).

| Reason (`ErrorInfo.reason`, domain `citizen.sumak`) | gRPC status |
|---|---|
| `VERSION_CONFLICT` | `ABORTED` |
| `IDEMPOTENCY_CONFLICT`, `PROFILE_SUSPENDED` | `FAILED_PRECONDITION` |
| `PROFILE_NOT_FOUND` | `NOT_FOUND` |
| `INVALID_REQUEST` (bad UUID, unsupported language) | `INVALID_ARGUMENT` |

Where each pattern is applied: logs (4 levels, no values) in `UpdateMyProfileService` and `CitizenGrpcService`;
OpenTelemetry server span per call in `CitizenGrpcService.handle`; idempotency in `UpdateMyProfileService` +
`PostgresCitizenStore`; optimistic concurrency in `CitizenProfile.changeDetails` + `PostgresCitizenStore.update`;
outbox in `ProfileEventRecorder.updated`; SOLID: ports `IdempotencyStore`/`UpdateMyProfileUseCase`, adapters in `adapter.*`.
Local to QA parity: no host name or port is hard-coded; the same environment variables apply (`SUMAK_ENV`, gRPC token,
datasource, Kafka, OTLP endpoint). Verified locally by `infra/local/smoke.sh`.

## UpdateMyConsent (SCRUM-221, slice 2)

`CitizenProfileService/UpdateMyConsent` records a grant or revocation of the holder for a `purpose` and `policy_version`
(`channel` MOBILE or WEB). Flyway V4 `citizen_consent` is append-only (FK to `citizen_profile`, index for the latest
decision). `UpdateMyConsentService` runs one transaction: lock the profile, replay or reject by `idempotency_record`,
compare with the latest decision (same outcome on the same policy version is a no-op: no row, no event), append the
decision, advance the profile version and append `ConsentChanged` (references and purpose code only, never a value).
Nothing is preselected and a revocation is accepted even for a suspended profile. Reasons reuse the table above.
Where applied: logs/OTel in `UpdateMyConsentService` and `CitizenGrpcService.handle`; idempotency via
`IdempotencyStore` (`Entry.resourceRef` carries the consent ref for replays); outbox in `ProfileEventRecorder.consentChanged`;
SOLID: ports `ConsentStore`/`UpdateMyConsentUseCase`. Verified locally by `infra/local/smoke.sh`.

Next slices of SCRUM-221: devices, preferences, contact cipher, `CompleteProfile`, admin reads.

Not delivered (follow-up tickets): outbox publication (CitizenProfileCompleted/Updated, ConsentChanged), consent, device, preference and
data-subject-request tables, contact and birth-date ciphers, update/admin gRPC operations, GraphQL (owned
by the BFF), local compose entry.

### Assumptions to confirm (docs have gaps)

- `registry_ref`, `display_name`, `parish_ref` are NOT NULL in the dictionary but IdentityLinked does not
  carry them. They are nullable in V1 until `CompleteProfile`.
- The inbox table `processed_event` is not in the dictionary; it is required by `docs/11_Contratos/01`.
- Payload `status` uses the same values as the profile status (AsyncAPI `AccountStatus`).
- The first event of an account must be `aggregateVersion = 1`; later events must be the exact successor.
  A gap is logged at WARN, nothing is recorded and the watermark does not move (reconcile from a snapshot).
- `channel = STAFF` creates no citizen profile; the event is recorded in the inbox only.
- A status moving backwards (for example ACTIVE to PENDING) is refused (dictionary rule); it is a permanent
  error, not a retry.

## Kafka consumer (SCRUM-219)

`adapter.in.kafka` feeds `IdentityLinkedUseCase` (implemented by `ApplyIdentityLinkedService`). Off by default.

- Topic: `{env}.sumak.identity.restricted.v1` (shared by the three identity facts, ADR-0011; other event types
  are skipped and committed). The ticket text named `sumak.identity.identity-linked.v1`; the contract package and
  identity-svc publish to the `restricted` topic, so that one is used. Dead-letter topic:
  `{env}.sumak.citizen-profile.dlq.v1` (event id, error code, digest, source offsets; no payload, no PII).
  `SUMAK_ENV` outside dev/qa/prod maps to `dev` with a WARN, as identity-svc does.
- Offset: auto-commit is off; `commitSync` runs only after the apply returned, i.e. after the local PostgreSQL
  transaction committed (inbox + effect). A failed commit only means redelivery: the inbox makes it a duplicate.
- Digest: SHA-256 of the raw record bytes. Same event id with other bytes is `EVENT_INTEGRITY`.
- Retry: the apply is idempotent by inbox, so it runs under `sumak-resilience` (retry with backoff and jitter,
  circuit breaker, timeout per attempt). Only database failures and timeouts are retried.
- Outcomes: applied/duplicate/ignored channel/other event type: commit. Permanent errors (malformed, integrity,
  domain rule) and exhausted retries: publish to the dead-letter topic, then commit. `VERSION_GAP`, open circuit or
  an unconfirmed dead letter: WARN/ERROR, partition paused and sought back, no commit, retried after
  `CITIZEN_KAFKA_PAUSE` (a gap stays until the missing version is redelivered or reconciled).
- Correlation: `x-correlation-id` header into MDC (generated when absent); W3C `traceparent` header becomes the
  parent of a CONSUMER span. The urna does not use this service.

| Variable | Meaning | Default |
|---|---|---|
| `CITIZEN_KAFKA_ENABLED`, `CITIZEN_KAFKA_BOOTSTRAP_SERVERS` | Turn the consumer on; broker address (required when on) | false, empty |
| `CITIZEN_KAFKA_APPLY_TIMEOUT`, `CITIZEN_KAFKA_APPLY_RETRY_ATTEMPTS` | Per-attempt timeout, attempts | PT5S, 3 |
| `CITIZEN_KAFKA_BREAKER_FAILURES`, `CITIZEN_KAFKA_BREAKER_OPEN` | Circuit breaker | 5, PT30S |
| `CITIZEN_KAFKA_PAUSE` | Pause before re-trying a blocked record | PT30S |

Evidence: `IdentityLinkedConsumerKafkaIT` (Testcontainers Kafka + PostgreSQL: one profile and one inbox row after a
replay, changed digest to the dead-letter topic with ERROR, gap pauses with WARN), `IdentityLinkedConsumerTest`
(fake consumer), `HexagonalArchitectureTest` (Kafka types only in `adapter.in.kafka`).

## Architecture

Hexagonal under `ec.gob.sumak.citizen`: `domain` (pure Java), `application` (use cases + `application.port`),
`adapter.in` (gRPC), `adapter.in.kafka` (consumer), `adapter.out` (PostgreSQL). `HexagonalArchitectureTest`, `LoggingArchitectureTest` and
`ObservabilityArchitectureTest` enforce the boundaries, the log guards and ADR-0008. No business REST: the
only HTTP surface is `/health/*` (actuator).

## Configuration

| Variable | Meaning | Default |
|---|---|---|
| `CITIZEN_DB_URL`, `CITIZEN_DB_USERNAME`, `CITIZEN_DB_PASSWORD` | Runtime role connection (`citizen_runtime`) | required |
| `CITIZEN_DB_MIGRATION_USERNAME`, `CITIZEN_DB_MIGRATION_PASSWORD` | Migration role (`citizen_migration`), profile `migration` only | required for migration |
| `CITIZEN_GRPC_PORT` | gRPC port | 9090 |
| `CITIZEN_GRPC_SERVICE_TOKEN` | Bearer credential of the calling service (BFF). Empty: every call is refused | empty |
| `CITIZEN_READ_TIMEOUT`, `CITIZEN_READ_RETRY_ATTEMPTS`, `CITIZEN_READ_BREAKER_FAILURES`, `CITIZEN_READ_BREAKER_OPEN` | Read resilience | PT2S, 3, 5, PT30S |
| `OTEL_EXPORTER_OTLP_ENDPOINT`, `OTEL_TRACES_SAMPLER_ARG`, `SUMAK_ENV`, `APP_VERSION`, `SUMAK_LOG_LEVEL` | Observability and logging | see ADR-0008 |

Local credentials come from `infra/local/.env.example` (`CITIZEN_MIGRATION_PASSWORD`,
`CITIZEN_RUNTIME_PASSWORD`); never reuse them outside the local stack.

## Local run

CI runs `:services:citizen-profile-svc:test` (including ArchUnit) alongside the
three shared libraries. The separate `:services:citizen-profile-svc:integrationTest`
task needs Docker for PostgreSQL and Kafka. Test Suite uploads JUnit XML and HTML
reports; missing or empty component results and skipped integration tests block
the gate even when Gradle exits successfully.

```bash
./gradlew :services:citizen-profile-svc:check          # unit, ArchUnit, logging, security, Testcontainers
./gradlew :services:citizen-profile-svc:bootJar
docker build -f services/citizen-profile-svc/Dockerfile -t citizen-profile-svc:local .

# Database from the local stack (infra/local/README.md): ./infra/local/stack.sh up core
# Migrate once (exits by itself):
SPRING_PROFILES_ACTIVE=migration CITIZEN_DB_URL=jdbc:postgresql://localhost:15432/sumak_citizen \
  CITIZEN_DB_USERNAME=citizen_runtime CITIZEN_DB_PASSWORD=<CITIZEN_RUNTIME_PASSWORD> \
  CITIZEN_DB_MIGRATION_USERNAME=citizen_migration CITIZEN_DB_MIGRATION_PASSWORD=<CITIZEN_MIGRATION_PASSWORD> \
  java -jar services/citizen-profile-svc/build/libs/citizen-profile-svc-*.jar
# Run:
CITIZEN_DB_URL=jdbc:postgresql://localhost:15432/sumak_citizen CITIZEN_DB_USERNAME=citizen_runtime \
  CITIZEN_DB_PASSWORD=<CITIZEN_RUNTIME_PASSWORD> CITIZEN_GRPC_SERVICE_TOKEN=<local-token> \
  java -jar services/citizen-profile-svc/build/libs/citizen-profile-svc-*.jar
```

Integration tests (`*IT`) need Docker. Unit tests need no database or credentials.

## Outbox and Kafka relay (SCRUM-220)

- A profile change writes exactly one `outbox_event` row in the same transaction (`UnitOfWork`), so a
  rollback leaves zero rows. Today the IdentityLinked flow records `CitizenProfileUpdated`
  (`changedFieldCodes: ["status"]`) when the status changes; a new profile or a watermark-only change
  records nothing (the profile is not complete yet).
- `ProfileEventRecorder` also builds `CitizenProfileCompleted` and `ConsentChanged`. No existing
  operation completes a profile or stores consent, so these have no caller yet (tested only). Scoped
  exception: the `ConsentChanged` consumer (notification-svc) and the consent tables are outside this
  slice.
- The relay publishes at least once to `{environment}.sumak.citizen_profile.restricted.v1`, key =
  `aggregate_ref`, and marks `PUBLISHED` only after the broker acknowledged (acks=all, idempotent
  producer, 2 s request / 4 s delivery timeout). The `traceparent` travels as a record header only.
  A failure keeps the same event id pending with capped exponential backoff (1 s doubling to 60 s,
  stored in `next_attempt_at`); several instances are safe (`FOR UPDATE SKIP LOCKED`, lowest pending
  version per aggregate first).
- Envelope: AsyncAPI shape with sorted keys and `aggregateVersion` as a string; payloads carry
  references, status codes and field names only (never values, names or cedula).
- Off by default: `CITIZEN_OUTBOX_RELAY_ENABLED=true` plus `CITIZEN_OUTBOX_KAFKA_BOOTSTRAP_SERVERS`
  (falls back to `CITIZEN_KAFKA_BOOTSTRAP_SERVERS`); `CITIZEN_OUTBOX_RELAY_DELAY` (default `PT1S`).
- Troubleshooting: `EVENT_NOT_ACKNOWLEDGED` WARN means the broker did not answer; the event stays
  pending and retries by itself. `RELAY_PASS_FAILED` ERROR means the store failed during a pass.

## Troubleshooting

- `UNAUTHENTICATED` on every call: `CITIZEN_GRPC_SERVICE_TOKEN` is empty or the caller sent another
  `authorization: Bearer` value. A WARN with `error_code=SERVICE_TOKEN_MISSING` is logged at startup.
- `UNAVAILABLE / STORE_UNAVAILABLE`: PostgreSQL did not answer within the timeout and retries, or the
  circuit is open (`error_code=CIRCUIT_OPEN` in the logs). It closes by itself after the open duration.
- `NOT_FOUND / PROFILE_NOT_FOUND`: no IdentityLinked event was applied for that account reference yet.
- `VERSION_GAP` WARN: an earlier identity event is missing; nothing was recorded. Redeliver the missing
  version, then the later event applies in order.
- `EVENT_INTEGRITY` ERROR: an event id arrived with different content; investigate the producer, do not
  retry.
