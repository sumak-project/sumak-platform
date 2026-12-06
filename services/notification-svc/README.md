# Notification Service

## Purpose and ownership

`notification-svc` (bounded context NOTIF, domain D7) owns the in-app notification inbox, templates,
and (in later slices) preferences, destinations and deliveries in its own PostgreSQL database
`sumak_notification`. Authoritative sources: `docs/03_Microservicios/01_Catalogo.md`,
`docs/10_Datos/notification-svc.md`, `docs/11_Contratos/01` (events, RabbitMQ tasks, webhook),
`docs/11_Contratos/02` (gRPC operations), `docs/07_Integraciones/02_n8n_campo_y_Telegram_detalle.md`.
`docs/` is a local read-only source and is not in Git.

## Scope delivered (SCRUM-204, first vertical slice)

SCRUM-204 as written (Kafka consumers, RabbitMQ with DLQ, signed Telegram adapter, destination
encryption) is too large for one bounded PR. This slice delivers the in-app inbox end to end; the rest
is split into follow-up tickets (see below).

| Area | Delivered |
|---|---|
| gRPC | `sumak.notification.v1.NotificationService` (`contracts/protobuf/notification/v1`): `RequestNotification` (= `requestTransactionalNotification`), `MyNotifications`, `MarkNotificationRead`, `CountUnread` |
| Domain | `InboxNotification` (read once, idempotent), `MessageTemplate` (declared variables only, safe rendering) |
| Persistence | Flyway `V1`: `notification_template`, `notification_inbox` (UQ recipient+event+type), `idempotency_record` |
| Idempotency | Command id + request digest (`idempotency_record`), natural key recipient/event/template; effect and record in one transaction; one re-read after a concurrent insert |
| Resilience | `sumak-resilience` pipelines (retry with jitter, circuit breaker, timeout per attempt) on reads and on the command writes, which are idempotent |
| Observability | `sumak-logging` JSON logs (4 levels), `sumak-observability` OTLP spans, `correlation_id` from the gRPC header |

### Not delivered (follow-up tickets in epic SCRUM-211)

Kafka consumers (`IncidentStatusChanged`, `AccountSuspended`) with `inbox_event`; outbox
(`outbox_event`, `NotificationCreated`/`NotificationRead`); `notification_preference`,
`notification_destination` (encrypted) and `notification_delivery` with the state machine; RabbitMQ
`notification.deliver` tasks with DLQ; Telegram adapter through the signed n8n webhook; GraphQL
exposure (owned by the BFF); template administration. Any outbound channel call (Telegram, FCM) will
declare its own pipeline: retry only when protected by a delivery key, UNKNOWN outcomes reconciled,
never blindly repeated.

### Assumptions to confirm (docs have gaps)

- Scope of the idempotency key is the authenticated service credential (constant `service-credential`);
  per-caller scopes need caller identity in the transport, which is not defined yet.
- `message_type` equals the template code (`varchar(45)` in `notification_inbox`; the template code
  is `varchar(60)` in the dictionary, so codes are limited to 45 characters, `[A-Z][A-Z0-9_]*`).
- Only the `IN_APP` channel and language `es` are served in this slice.
- `payload_redacted` stores the allowed variables the caller sends. The caller is responsible for not
  sending personal data; keys are `snake_case`, at most 10 variables, values up to 120 characters
  without control characters. Variable values are never logged nor put in spans.
- `markNotificationRead` carries a `command_id` per contract but is idempotent by nature (the first
  read instant is kept), so no `idempotency_record` row is written for it.
- A notification of another recipient is reported as `NOTIFICATION_NOT_FOUND` (existence is not
  disclosed). The recipient reference is trusted from the authenticated BFF; end-user authentication is
  the BFF's job.
- Templates have no administration API yet: they are inserted by the migration role or a seed script;
  no template is seeded in production data.
- Dictionary note: `idempotency_record.status` defaults to `COMPLETED` here because the record is
  written in the same transaction as its effect (no PENDING state is needed).
- The exact `IncidentStatusChanged` recipient resolution contract is undefined in the reviewed docs
  (SCRUM-204 blocker 1); it is the first item of the Kafka consumer follow-up.

## Architecture

Hexagonal under `ec.gob.sumak.notification`: `domain` (pure Java), `application` (use cases +
`application.port`), `adapter.in` (gRPC), `adapter.out` (PostgreSQL). `HexagonalArchitectureTest`,
`LoggingArchitectureTest` and `ObservabilityArchitectureTest` enforce the boundaries, the log guards and
ADR-0008. No business REST: the only HTTP surface is `/health/*` (actuator).

## Configuration

| Variable | Meaning | Default |
|---|---|---|
| `NOTIFICATION_DB_URL`, `NOTIFICATION_DB_USERNAME`, `NOTIFICATION_DB_PASSWORD` | Runtime role connection (`notification_runtime`) | required |
| `NOTIFICATION_DB_MIGRATION_USERNAME`, `NOTIFICATION_DB_MIGRATION_PASSWORD` | Migration role (`notification_migration`), profile `migration` only | required for migration |
| `NOTIFICATION_GRPC_PORT` | gRPC port | 9090 |
| `NOTIFICATION_GRPC_SERVICE_TOKEN` | Bearer credential of the calling service. Empty: every call is refused | empty |
| `NOTIFICATION_READ_*`, `NOTIFICATION_WRITE_*` (`TIMEOUT`, `RETRY_ATTEMPTS`, `BREAKER_FAILURES`, `BREAKER_OPEN`) | Resilience of reads and command writes | PT2S/PT3S, 3, 5, PT30S |
| `OTEL_EXPORTER_OTLP_ENDPOINT`, `OTEL_TRACES_SAMPLER_ARG`, `SUMAK_ENV`, `APP_VERSION`, `SUMAK_LOG_LEVEL` | Observability and logging | see ADR-0008 |

Local credentials come from `infra/local/.env.example` (`NOTIFICATION_MIGRATION_PASSWORD`,
`NOTIFICATION_RUNTIME_PASSWORD`); never reuse them outside the local stack.

## Local run

```bash
./gradlew :services:notification-svc:check          # unit, ArchUnit, logging, Testcontainers
./gradlew :services:notification-svc:bootJar
docker build -f services/notification-svc/Dockerfile -t notification-svc:local .

# Database from the local stack (infra/local/README.md): ./infra/local/stack.sh up core
# Migrate once (exits by itself):
SPRING_PROFILES_ACTIVE=migration NOTIFICATION_DB_URL=jdbc:postgresql://localhost:15432/sumak_notification \
  NOTIFICATION_DB_USERNAME=notification_runtime NOTIFICATION_DB_PASSWORD=<NOTIFICATION_RUNTIME_PASSWORD> \
  NOTIFICATION_DB_MIGRATION_USERNAME=notification_migration \
  NOTIFICATION_DB_MIGRATION_PASSWORD=<NOTIFICATION_MIGRATION_PASSWORD> \
  java -jar services/notification-svc/build/libs/notification-svc-*.jar
# Run:
NOTIFICATION_DB_URL=jdbc:postgresql://localhost:15432/sumak_notification \
  NOTIFICATION_DB_USERNAME=notification_runtime NOTIFICATION_DB_PASSWORD=<NOTIFICATION_RUNTIME_PASSWORD> \
  NOTIFICATION_GRPC_SERVICE_TOKEN=<local-token> \
  java -jar services/notification-svc/build/libs/notification-svc-*.jar
```

Integration tests (`*IT`) need Docker. Unit tests need no database or credentials. Use synthetic data
only; never real recipients, phone numbers, chat ids or tokens.

## Troubleshooting

- `UNAUTHENTICATED` on every call: `NOTIFICATION_GRPC_SERVICE_TOKEN` is empty or the caller sent another
  `authorization: Bearer` value (WARN `SERVICE_TOKEN_MISSING` at startup).
- `UNAVAILABLE / STORE_UNAVAILABLE`: PostgreSQL did not answer within the timeout and retries, or the
  circuit is open (`error_code=CIRCUIT_OPEN`); it closes by itself after the open duration.
- `NOT_FOUND / TEMPLATE_NOT_FOUND`: no active `IN_APP`/`es` template for the code; insert it with the
  migration role.
- `ALREADY_EXISTS / IDEMPOTENCY_CONFLICT`: the command id was reused with different content.
- `INVALID_ARGUMENT / INVALID_REQUEST`: malformed reference, template code, variable or cursor.
