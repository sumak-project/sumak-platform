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

Not delivered (follow-up tickets): the Kafka consumer adapter that calls `ApplyIdentityLinkedService`,
outbox publication (CitizenProfileCompleted/Updated, ConsentChanged), consent, device, preference and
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

## Architecture

Hexagonal under `ec.gob.sumak.citizen`: `domain` (pure Java), `application` (use cases + `application.port`),
`adapter.in` (gRPC), `adapter.out` (PostgreSQL). `HexagonalArchitectureTest`, `LoggingArchitectureTest` and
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
