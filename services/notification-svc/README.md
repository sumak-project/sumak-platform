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

## Event slice (local functional scope)

Every domain event produces (a) an `IN_APP` inbox notification for the affected user and (b) a
Telegram message when that user has an active Telegram destination. Delivered: Flyway `V3`
(`inbox_event`, `notification_destination`, `notification_delivery`, 18 seeded templates: 9 codes x
`IN_APP`/`TELEGRAM`, language `es`), the Kafka consumer, the Telegram adapter (signed n8n webhook),
gRPC `LinkTelegramDestination`/`UnlinkTelegramDestination` and the Keycloak login/logout poller.

| Event (source) | Topic | Template | Recipient | Variables |
|---|---|---|---|---|
| `IdentityLinked` (identity-svc) | `dev.sumak.identity.restricted.v1` | `IDENTITY_LINKED` | `payload.accountRef` | `occurred_at` |
| `RoleAssignmentChanged` (identity-svc) | same | `ROLE_ASSIGNMENT_CHANGED` | `payload.accountRef` | `occurred_at` |
| `AccountSuspended` (identity-svc) | same | `ACCOUNT_SUSPENDED` | `payload.accountRef` | `occurred_at`, `status` |
| `CitizenProfileCompleted` (citizen-profile-svc) | `dev.sumak.citizen_profile.restricted.v1` | `PROFILE_COMPLETED` | `payload.accountRef`, else `payload.citizenRef` | `occurred_at`, `status` |
| `CitizenProfileUpdated` | same | `PROFILE_UPDATED` | same | `occurred_at` |
| `ConsentChanged` | same | `CONSENT_CHANGED` | same | `occurred_at` |
| `ConfigurationRulePublished` (config-svc, flat payload, no `eventType`) | `sumak.config.configuration-rule-published.v1` | `CONFIG_RULE_PUBLISHED` | broadcast | `rule_code`, `rule_version`, `effective_from` |
| `IncidentStatusChanged` (incident-svc, flat payload, no `eventType`; SCRUM-338, migration V9, n8n contract 1.6.0) | `sumak.incident.incident-status-changed.v1` | `INCIDENT_STATUS_CHANGED` | `recipientRef` (required) | `occurred_at`, `status` (`ACCEPTED`/`REJECTED`) |
| Keycloak `LOGIN` / `LOGOUT` (poller) | Keycloak admin events API | `LOGIN_SUCCEEDED` / `LOGOUT_SUCCEEDED` | Keycloak `userId` (UUID) | `occurred_at` |
| Keycloak `LOGOUT` with detail `reason=session_replaced` (poller, SCRUM-261) | Keycloak admin events API | `SESSION_REPLACED` ("Tu sesión se cerró porque iniciaste sesión en otro dispositivo"; migration V8, n8n contract 1.4.0) | Keycloak `userId` (UUID) | `occurred_at` |

Processing: `inbox_event` insert + IN_APP request (`RequestNotificationService`, deterministic
command id = UUID v5 of event, recipient and template) + `notification_delivery` row commit in one
transaction, so a redelivered event has no second effect. The Telegram send happens after commit on a
separate bounded sender thread; its failure never touches the in-app notification nor the consumer.
Delivery state machine: `PENDING`, claimed as `UNKNOWN/IN_FLIGHT` before the send, then `SENT`,
`FAILED`, `UNKNOWN`, or back to `PENDING` only when the receiver certainly did not process it (HTTP
429, `RETRY`), at most 3 attempts. `UNKNOWN` is never resent. A sweeper (`PT30S`) retries stale
`PENDING` rows. Unknown event types: WARN and offset committed. Malformed or permanently rejected
records go to `dev.sumak.notification.dlq.v1` (ids, error code and SHA-256 digest only, no payload);
infrastructure failures (store down, circuit open) pause the partition and never reach the DLQ.

### Recipient identity finding (verified in code)

- identity-svc events: `aggregateRef == payload.accountRef == identity account id`.
- citizen-profile-svc events: `aggregateRef == payload.citizenRef == citizen_profile.id`, a random UUID
  generated by citizen-profile-svc (`ApplyIdentityLinkedService`), NOT the identity account id. The
  payload carries no `accountRef` (`ProfileEventRecorder`). So the citizen recipient is the profile id
  and does not match the identity account id used by the other events.
- Consequence: a user's inbox is split across two ids unless the BFF queries both, or citizen-profile
  adds `accountRef` to its three payloads (additive, recommended). The mapper already prefers
  `payload.accountRef` when present, so that producer change needs no change here.
- Keycloak `userId` is also an independent id; it matches the identity account id only if identity-svc
  uses the Keycloak subject as account id (not verified).

### Broadcast rule (`ConfigurationRulePublished`)

Delivered to every distinct `recipient_ref` known in `notification_inbox` or
`notification_destination`, ordered by id and capped at 500 (`ProcessDomainEventService.BROADCAST_LIMIT`).
Rationale: this service owns no user directory; the cap bounds the transaction. Users the service has
never seen get nothing, and above 500 recipients the rest are skipped (documented limit, not a
guarantee of fan-out).

### Telegram webhook (body v1.2) and gRPC

Signed like config-svc: headers `X-Sumak-Credential` and `X-Sumak-Signature: v1=hex(HMAC-SHA256(body))`,
body at most 4096 bytes, HTTPS only, credential different from the HMAC key, optional pinned
self-signed certificate. Body:
`{"deliveryId":uuid,"destinationRef":"RECIPIENT_CHAT","chatId":"<digits>","templateCode":"...","variables":{...},"sentAt":iso,"nonce":32 hex}`.
Variables are limited to the n8n allowlist subset `occurredAt`, `status`, `ruleCode`, `ruleVersion`,
`effectiveFrom` (internally snake_case, mapped by the adapter; anything else is dropped).
`LinkTelegramDestination(recipient_ref, phone_e164, chat_id, command_id)` is an idempotent upsert
(`LINKED`/`UNCHANGED`); only the SHA-256 of the phone is stored. `UnlinkTelegramDestination` returns
`UNLINKED`/`NOT_LINKED`. Same service-token interceptor.

### Connect with Telegram (SCRUM-204, additive)

The user links their own chat without anyone typing or knowing the chat id. Only n8n talks to Telegram;
notification-svc never holds the bot token.

1. `CreateTelegramLink(recipient_ref, display_name, phone_e164?, command_id)` returns
   `https://t.me/<bot>?start=<token>` and `expires_at` (15 minutes). The token is 43 random URL-safe
   characters; only its SHA-256 is stored (`telegram_link_token`, migration `V4`), with the recipient, the
   display name (welcome only) and an optional phone hash. Each call supersedes the earlier unused link of
   that recipient, so a repeated `command_id` simply issues a new link (the token cannot be replayed from a
   hash). Expired or used rows are purged on the next create.
2. The user opens the link; n8n receives `/start <token>` and calls the internal endpoint
   `POST :8081/internal/telegram/link` with body `{token, chatId}` (at most 4096 bytes), signed like the
   outbound webhook: `X-Sumak-Credential` and `X-Sumak-Signature: v1=hex(HMAC-SHA256(body))`, constant-time
   comparison, fail closed without both secrets.
3. A valid, unused, unexpired token links the destination (`LinkTelegramDestination` rules), is marked used
   by the SHA-256 of that chat and sends the `TELEGRAM_WELCOME` message through the existing signed webhook
   (stable `deliveryId`, so a retry never duplicates it). The same chat retrying gets `200` again; any other
   case (unknown, used by another chat, expired) is one generic `404 {"error":"LINK_INVALID"}`.
   `401` bad signature, `413` oversized, `400` malformed, `503` store unavailable.

`GetTelegramLinkStatus(recipient_ref)` (read-only) returns `state`: `LINKED` (active Telegram destination),
`PENDING` (an unused, unexpired link token was issued) or `NOT_LINKED`; a malformed `recipient_ref` is
`INVALID_ARGUMENT`. Clients use it to decide whether to offer "Connect with Telegram".

A destination linked this way has no phone, so `notification_destination.phone_hash` became nullable.
Limitation: the issued token is not recoverable, so `command_id` is validated but not replayable.

### FCM push channel (SCRUM-248, part A)

Devices are destinations of channel `FCM` in `notification_destination` (migration V5): one per
`(recipient_ref, device_key)`, platform `WEB`/`ANDROID`/`IOS`, token stored in `chat_id` (plain text
locally; KMS envelope encryption is the same follow-up as Telegram). `DeviceDestinationService`
registers/rotates (idempotent by command id and device key), revokes one device and revokes all
devices (logout, consent withdrawal). `FcmHttpV1Gateway` sends through the FCM HTTP v1 API with a
Google service account: it signs the OAuth JWT (RS256) with the JDK, caches the access token and
maps `404`/`UNREGISTERED` to `INVALID_TOKEN` (device to disable), `429`/`401` to retryable and
network errors to `UNKNOWN` (never resent). No vendor SDK is used. FCM templates exist for the nine
codes. The gateway bean exists only when `NOTIFICATION_FCM_CREDENTIAL_FILE` is set (a mounted file,
never committed).

### FCM fan-out, device gRPC and logout revocation (SCRUM-249, part B)

- **Fan-out:** for every supported event, `ProcessDomainEventService` inserts one `PENDING` FCM
  delivery per active device of the recipient, in the same transaction as the inbox row (migration
  V6 adds `notification_delivery.destination_ref`; FCM rows are unique per `(event, device)`,
  Telegram rows per `(event, recipient)`). `FcmDeliveryService` sends after the commit on its own
  executor with the Telegram state machine (`PENDING` -> claimed `UNKNOWN`/`IN_FLIGHT` -> `SENT`,
  `FAILED`, `UNKNOWN`; at most 3 attempts on a retryable answer, an `UNKNOWN` delivery is never
  resent) and a sweeper (`sumak.notification.fcm.sweep-interval`, default `PT30S`). A token FCM
  rejects (`INVALID_TOKEN`) disables the device. A device revoked after queueing is never sent to
  (`FAILED`/`NO_DESTINATION`). Without `NOTIFICATION_FCM_CREDENTIAL_FILE` no FCM row is created.
- **gRPC (internal only):** `RegisterDevice` (`REGISTERED`/`UNCHANGED`, idempotent by `command_id`
  and `(recipient_ref, device_key)`, a new token rotates) and `RevokeDevice`
  (`REVOKED`/`NOT_REGISTERED`). These are the NOTIF side of `registerMyDevice`/`revokeMyDevice`;
  the GraphQL exposure belongs to the BFF.
- **Replaced session:** `KeycloakSessionReplaced` (a session ended by a newer sign-in) notifies like any event and does NOT revoke devices (the new browser keeps its push registration).
- **Logout:** a `KeycloakLogout` event revokes every FCM device of the user in the event
  transaction, before the fan-out, so neither the logout notice nor later events are pushed to a
  revoked device. The user registers the device again at the next login.
- **Tokens** are never logged, returned, put in broker messages or span attributes; the delivery
  row only references the device id.
- **Transport:** with `NOTIFICATION_RABBIT_HOST` set (SCRUM-224) both channels publish
  `taskId=deliveryId` after the commit to the durable exchange/queue `notification.deliver.v1`
  (publisher confirms, routing key `notification.deliver`). The worker in the same JAR
  (`NOTIFICATION_RABBIT_CONSUMER_ENABLED`) acks manually, retries through
  `notification.deliver.retry.v1` (TTL `NOTIFICATION_RABBIT_RETRY_DELAY_MS`, 30 s) and sends the
  task to `notification.deliver.dlq.v1` after 3 attempts or when the task is malformed. A broker
  failure leaves the row `PENDING` and the sweeper recovers it. Without the host the in-process
  executors are used. Messages carry only the delivery id.
- **Not covered:** revocation on consent withdrawal (no `citizen-profile-svc` event carries it
  yet) and real FCM delivery (`NOT_RUN` until a non-production credential is approved).

### Outbox, inbox digest and suspension (SCRUM-223)

- **Outbox (migration V7, `outbox_event`, same shape as citizen-profile-svc):** a new in-app
  notification appends `NotificationCreated` (`notificationRef`, `recipientRef`, `type` = template
  code, `version`) and the first read appends `NotificationRead` (`notificationRef`, `recipientRef`,
  `readAt`, `version`), in the same transaction as the inbox change (a rolled-back change leaves no
  row; a duplicate request or a second read appends nothing). `version` is the notification row
  version (1 on creation, 2 on read). Envelope is the ADR-0011 one used by identity-svc
  (`aggregateType=notification`, `audience=restricted`, `producer=notification-svc`, `correlationId`
  when the MDC holds a UUID). Payloads carry no variable values, text or contact data. The Kafka key
  is `recipientRef`; per-notification order is by version. Rows are always written and stay `PENDING`
  until the relay is enabled.
- **Relay:** `OutboxRelayService` leases due rows with `SKIP LOCKED`, publishes synchronously
  (`acks=all`, idempotent producer, `traceparent` as a header only), marks `PUBLISHED` only after the
  broker acknowledged, otherwise reschedules with capped exponential backoff (1 s to 60 s). Logs carry
  event ids only. With the relay enabled and no broker or topic the application fails at startup.
- **Inbox digest (V7, `inbox_event.payload_digest`, nullable):** the consumer stores the SHA-256 hex of
  the canonical event (`DomainEvent.digest()`: type, `occurredAt`, aggregate and sorted scalar payload
  fields). Same `event_id` + same digest (or a row from before V7, which has none) = no-op. Same
  `event_id` + another digest = no effect, WARN with `error_code=EVENT_DIGEST_MISMATCH` (event id only,
  never the payload), the record goes to the existing dead-letter topic with that error code and the
  offset is committed after the DLQ publish (if the DLQ is unavailable the partition pauses, as for any
  rejection).
- **`AccountSuspended`:** besides the in-app notification, every `PENDING` FCM and Telegram delivery of
  the account (queued or in retry) becomes `CANCELLED` (V7 adds the status; reason code
  `ACCOUNT_SUSPENDED`), so no claim, sweep or RabbitMQ task sends it. In-app rows, `SENT`/`FAILED`
  deliveries and a delivery already claimed in flight (`UNKNOWN`) are untouched; it runs once per event
  (idempotent by the inbox). Cancellation happens before this event's own deliveries are created, so
  the suspension notice itself is still delivered to the account's channels.

### Not delivered

`chat_id` is stored in plain text locally (encryption at rest with KMS is a follow-up before any shared
environment); `DeliveryRequested` outbox event, `notification_preference`/consent
checks before sending, a DLQ redrive tool, GraphQL exposure (BFF), template
administration, ResolveByPhone, a Kafka Testcontainers IT of the consumer loop (the loop is covered
with `MockConsumer`), and the DLQ reprocessing tool. Telegram is sent without checking the user's
consent: the consent/notification components of `docs/07_Integraciones/02` are outside this slice.
The Keycloak poller needs realm event storage enabled (`LOGIN`, `LOGOUT`, admin events API) and a
service account with `view-events`; the Keycloak realm file is owned elsewhere. It only looks at
events newer than start-up minus `NOTIFICATION_KEYCLOAK_LOOKBACK` (`PT5M`), polls by date only
(Keycloak filters by day) and keeps an in-memory seen set; the `inbox_event` table is the real dedupe.
Nothing here was run against real Kafka, n8n or Keycloak: evidence is unit, ArchUnit and PostgreSQL
Testcontainers tests.

### Assumptions to confirm (docs have gaps)

- Scope of the idempotency key is the authenticated service credential (constant `service-credential`);
  per-caller scopes need caller identity in the transport, which is not defined yet.
- `message_type` equals the template code (`varchar(45)` in `notification_inbox`; the template code
  is `varchar(60)` in the dictionary, so codes are limited to 45 characters, `[A-Z][A-Z0-9_]*`).
- The inbox serves `IN_APP`/`es`; `TELEGRAM` templates are validated here and rendered by n8n from the template code.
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
- `IncidentStatusChanged` notices name no incident: the event carries no readable code, `reasonCode` is not
  shown and there is no deep link. A producer contract change would be needed for that.

## Architecture

Hexagonal under `ec.gob.sumak.notification`: `domain` (pure Java), `application` (use cases +
`application.port`), `adapter.in` (gRPC, `kafka`, `keycloak`), `adapter.out` (PostgreSQL, signed n8n webhook). `HexagonalArchitectureTest`,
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
| `NOTIFICATION_KAFKA_BOOTSTRAP_SERVERS` | Broker; empty disables the consumer | empty |
| `NOTIFICATION_KAFKA_ENABLED`, `_GROUP_ID`, `_TOPICS`, `_DLQ_TOPIC`, `_PAUSE_DURATION` | Consumer: switch, group, comma-separated topics, dead-letter topic, pause of a blocked partition | true, `notification-svc`, the 4 topics above, `dev.sumak.notification.dlq.v1`, PT30S |
| `NOTIFICATION_EVENT_APPLY_TIMEOUT`, `_APPLY_RETRY_ATTEMPTS`, `_BREAKER_FAILURES`, `_BREAKER_OPEN` | Resilience of one event transaction | PT30S, 3, 5, PT30S |
| `NOTIFICATION_N8N_WEBHOOK_URL`, `_CREDENTIAL`, `_HMAC_KEY`, `NOTIFICATION_N8N_PINNED_CERT_PATH` | Signed webhook; empty URL disables Telegram. HTTPS only, credential must differ from the key, PEM pins a self-signed certificate | empty |
| `NOTIFICATION_TELEGRAM_BOT_USERNAME` | Bot of the "Connect with Telegram" deep link (`https://t.me/<bot>?start=<token>`); empty: `CreateTelegramLink` answers `UNAVAILABLE` | empty (local compose: `SumakLocalBot`) |
| `NOTIFICATION_TELEGRAM_INBOUND_CREDENTIAL`, `NOTIFICATION_TELEGRAM_INBOUND_SECRET`, `NOTIFICATION_TELEGRAM_INBOUND_PORT` | Credential and HMAC key (must differ) of the signed completion endpoint n8n calls, and its port. Both secrets empty: the listener is not opened | empty, `8081` |
| `NOTIFICATION_FCM_CREDENTIAL_FILE` | Path of the Google service account JSON mounted in the container; empty: no push is sent | empty |
| `NOTIFICATION_OUTBOX_RELAY_ENABLED` | Starts the outbox relay (events stay `PENDING` while off). Needs the topic and a broker | false |
| `NOTIFICATION_OUTBOX_TOPIC` | Kafka topic of `NotificationCreated`/`NotificationRead`. Deployment configuration with no default: enabled without it, startup fails (local compose sets the `dev.` name, QA/PROD their own) | empty |
| `NOTIFICATION_OUTBOX_KAFKA_BOOTSTRAP_SERVERS` | Broker of the relay; falls back to `NOTIFICATION_KAFKA_BOOTSTRAP_SERVERS` | empty |
| `NOTIFICATION_OUTBOX_RELAY_DELAY` | Pause between relay passes | PT1S |
| `NOTIFICATION_TELEGRAM_SWEEP_INTERVAL` | Retry of stale `PENDING` deliveries | PT30S |
| `NOTIFICATION_KEYCLOAK_BASE_URL`, `_REALM`, `_CLIENT_ID`, `_CLIENT_SECRET`, `_POLL_INTERVAL`, `_LOOKBACK`, `_ALLOW_HTTP` | Login/logout poller (client credentials); empty base URL disables it; HTTP only with `_ALLOW_HTTP=true` (local) | disabled, PT5S, PT5M, false |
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
- Outbox rows stay `PENDING`: `NOTIFICATION_OUTBOX_RELAY_ENABLED` is off, or the broker is unreachable
  (WARN `EVENT_NOT_ACKNOWLEDGED`, retried with backoff).
- `EVENT_DIGEST_MISMATCH` in the DLQ: a producer reused an `eventId` with different content; investigate the producer.
- `NOT_FOUND / TEMPLATE_NOT_FOUND`: no active `IN_APP`/`es` template for the code; insert it with the
  migration role.
- `ALREADY_EXISTS / IDEMPOTENCY_CONFLICT`: the command id was reused with different content.
- `INVALID_ARGUMENT / INVALID_REQUEST`: malformed reference, template code, variable or cursor.
