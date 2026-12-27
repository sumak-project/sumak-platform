# Config Service

## Purpose and ownership

`config-svc` owns versioned configuration parameters and effective policy rules in the CFG
bounded context. It is the sole owner of its future `sumak_config` PostgreSQL database.

## Current scope

SCRUM-79 provides only the Java 21 and Spring Boot hexagonal service skeleton:

- pure Java domain;
- application use cases;
- inbound and outbound ports;
- inbound and outbound adapters;
- a minimal Spring Boot entry point; and
- technical health and info actuator endpoints.

SCRUM-91 adds a bounded in-memory publication implementation for local validation. A publication
uses an explicit expected version, atomically supersedes the current rule revision, appends a
versioned outbox record, and stores an idempotent command receipt under one synchronized store
operation. Stale concurrent publishers fail without blind retry, while published history remains
available. No business REST API is exposed.

The in-memory adapter is not production persistence or broker delivery. The gRPC adapter and its
authorization are described below; GraphQL, observability, recovery exercises, and measured
load/stress validation remain future work.

## Architecture boundaries

Dependencies point inward. The domain must not import Spring, persistence, messaging, AWS, or
transport types. This module must not depend on another service module or share domain and
persistence classes across bounded contexts. Integrations will use versioned contracts.

`HexagonalArchitectureTest` (run by `test`) keeps persistence and transport types inside
`adapter`, forbids imports from any other `ec.gob.sumak` package except the generated
`contracts` types, and forbids business REST and JPA. Each rule also runs against violating
classes under `src/test/java/ec/gob/sumak/config/architecture/fixtures` and must fail there;
there is no JPA fixture because no JPA library is on the classpath.

## Local commands

From the repository root:

```bash
./gradlew :services:config-svc:compileJava
./gradlew :services:config-svc:test
./gradlew :services:config-svc:check
./gradlew :services:config-svc:bootJar
```

Integration tests (`*IT`, run by `integrationTest` and `check`) require Docker. Unit tests need no
database, broker, cloud resource, or credentials.

## Database

SCRUM-89 adds the Flyway migration `V1__create_config_schema.sql` for the six tables of the CFG data
dictionary. The PostgreSQL adapters described below use `configuration_parameter`,
`configuration_revision` and `idempotency_record`; no application code uses the other tables yet.

Roles come from `infra/accounts/sumak-dev/us-east-1/dev/postgresql/bootstrap.sql`: `config_owner`
owns the objects, `config_migration` may assume it, and `config_runtime` has no DDL.

| Variable | Used by |
|---|---|
| `CONFIG_DB_URL` | runtime and migration |
| `CONFIG_DB_USERNAME`, `CONFIG_DB_PASSWORD` | runtime (`config_runtime`) |
| `CONFIG_DB_MIGRATION_USERNAME`, `CONFIG_DB_MIGRATION_PASSWORD` | `migration` profile only |

Supply credentials from the environment's secret store. Before starting the service, run the
migration once with `SPRING_PROFILES_ACTIVE=migration`; it also needs the runtime variables, applies
the migrations as `config_owner`, and exits. The service itself never migrates. Readiness includes
the database check. In DEV,
`scripts/dev/deploy_dev_service.sh config <digest>` creates these variables from Secrets Manager,
runs the migration Job and installs the chart
([handoff](../../infra/evidence/SCRUM-156-163-dev-deploy.md)).

The `*IT` classes run with `./gradlew :services:config-svc:integrationTest` (also part of
`check`) and need Docker. They use `postgres:16-alpine` containers prepared with the DEV
`bootstrap.sql`, migrate from an empty database and cover persisted values, constraint violations,
outbox rollback, idempotency and role isolation: `config_runtime` runs no DDL, and the Config
roles cannot connect to `sumak_identity`. Add `--rerun-tasks` when the output is used as
evidence, so that no result is reused. Restore checks are not covered.

Choices where the dictionary is silent or open:

- Overlap of `PUBLISHED` revisions of one parameter is rejected by an exclusion constraint
  (`btree_gist`) over half-open `[effective_from, effective_until)` intervals.
- `policy_rule_version.effective_until` may equal `effective_from`; no overlap rule is documented
  for policy rules.
- `outbox_event.schema_version` must be positive, as in `inbox_event`.
- Historical value immutability is not enforced by the database.
- The bootstrap default privileges also give `config_runtime` data access to
  `flyway_schema_history`.

## Versioned parameters

SCRUM-82 adds typed parameters and PostgreSQL adapters to register parameters and publish revisions,
following [the CFG data dictionary](../../docs/10_Datos/config-svc.md). Age threshold updates are the only inbound
caller. Test evidence is local (unit and Testcontainers); the DEV calls are in the handoff.

- Value types: `INTEGER`, `DECIMAL`, `BOOLEAN`, `STRING`, `INTEGER_SET` (named integers under one
  version). The vocabulary was chosen here; the docs leave it undefined. Values have one canonical
  JSON form and must not hold secrets.
- Publication is one transaction: command claim, parameter row lock, expected-version check, closing
  of the prior revision and insert. The prior revision becomes `SUPERSEDED` with `effective_until`
  equal to the new start; its value is not changed.
- A new revision must start strictly later than the one it replaces. Any other backdating policy is
  undefined. Instants are kept at microsecond precision.
- Idempotency scope is the acting account plus `commandId`, with a SHA-256 digest of the request
  that excludes the revision id. The same digest returns the first result; a different digest
  conflicts. Failed publications leave no record. No expiry is set.
- Concurrency (SCRUM-83): publishers of one parameter are serialized by the parameter row lock, and
  `expectedVersion` is compared with the latest revision after the lock is held. Of two writers with
  the same expected version, one commits and the other gets `StaleConfigurationVersionException`
  (gRPC `ABORTED`) and leaves no revision or receipt. Nothing is retried
  automatically. The transaction sets `READ COMMITTED` itself, whatever the database default.
  `row_version` counts updates but is not the concurrency token.
- State transitions: the documented lifecycle is `DRAFT` to `PUBLISHED` to `SUPERSEDED`. The
  service implements only publication (a new revision is created as `PUBLISHED`) and
  `PUBLISHED` to `SUPERSEDED`; superseding a `DRAFT` or an already `SUPERSEDED` revision is
  rejected. No operation creates or publishes a draft, so `DRAFT` to `PUBLISHED` is not
  modelled. A stored `DRAFT` is never effective.
- Not covered: `enabled` is stored but not enforced.

## Outbox and `ConfigurationRulePublished`

SCRUM-78 appends the event in the publication transaction and adds a relay to Kafka, following
[the event contract](../../contracts/events/config-v1.asyncapi.yaml). The event name was decided in
SCRUM-85 (the data dictionary still says `ParameterChanged`). Evidence is local (unit and
Testcontainers tests). Delivery to the DEV demo broker was observed in
[the handoff](../../infra/evidence/SCRUM-156-163-dev-deploy.md).

| Variable | Default | Use |
|---|---|---|
| `CONFIG_OUTBOX_RELAY_ENABLED` | `false` | starts the relay; while off, events stay `PENDING` |
| `CONFIG_KAFKA_BOOTSTRAP_SERVERS` | none | required when the relay is enabled |

- Topic `sumak.config.configuration-rule-published.v1`, key `ruleId`. `ruleId` and `aggregateId` are
  the parameter id; `version` and `aggregateVersion` are the revision version. The payload holds only
  contract fields, no actor or value. `effectiveUntil` is omitted: a new revision has no end.
- A publication whose rule key exceeds the contract limit of 80 characters is rejected.
- Delivery is at least once. A row becomes `PUBLISHED` only after the broker acknowledges it
  (`acks=all`, idempotent producer). Retries keep the same `eventId`, with a delay doubling from 1 s
  to 60 s and no attempt limit, so a broker outage leaves events pending.
- Instances lease rows (`SKIP LOCKED`, 2 min lease). Only the lowest pending version of a rule is
  eligible, so a failing event holds back later versions of that rule. An expired lease can cause a
  duplicate; consumers deduplicate by `eventId` and keep the highest version.
- Not covered: Kafka TLS, authentication and ACLs, an environment topic prefix, dead-letter
  quarantine, outbox metrics and purge.

## Effective-date queries

SCRUM-84 adds `ConfigurationQueryService` for `Configuration(keys?, asOf?)` and
`GetEffectiveRule(ruleCode, asOf)`. The gRPC adapter calls it; age thresholds are described below. DEV reads are in the handoff.

The docs do not define the selection rules, so these were chosen to match the stored intervals:

- A revision is in force from `effectiveFrom` (inclusive) to `effectiveUntil` (exclusive).
- A superseded revision stays in force until its successor starts. A revision published for a
  future date is not returned before that date. The returned state is the stored one, so the
  revision in force can read `SUPERSEDED`.
- `Configuration` without `asOf` reads the current instant; without keys (null or empty) it reads
  every key. Results are ordered by key, and keys with nothing in force are omitted.
- `GetEffectiveRule` requires `asOf`; `ruleCode` is the parameter key. No revision in force is an
  empty result. Mapping to transport errors is left to the adapter.
- `enabled` does not filter results.
- Queries only read; no revision or previously frozen reference changes.

## Age thresholds

SCRUM-87 adds `AgeThresholdQueryService` for `AgeThresholds(asOf?)`, built on the effective-date
selection above. The gRPC adapter calls it.

The docs name the three ages ([RF-CFG-01..03](../../docs/01_Producto/Requisitos_Trazados/RF_CFG.md))
but not how they are stored, so these were chosen:

- One parameter with key `AGE_THRESHOLDS` and type `INTEGER_SET`, with the members
  `registrationAge`, `voteAge` and `incidentAge`. `ruleVersion` is the version of its revision in
  force. Other members are not exposed; the survey threshold is deferred (`RF-CFG-04`).
- No threshold has a default and no value is seeded. Nothing in force raises
  `AgeThresholdsUnavailableException`. A value that is not an integer set, or an age that is missing,
  negative or beyond a 32-bit integer, raises `InvalidAgeThresholdsException`; no partial result is
  returned.
- Reads apply no eligibility range; updates are validated as described below.
- The gRPC adapter maps these errors; GraphQL does not exist in this service.

## Age threshold updates

DEV calls, including a denied caller, are recorded in
[the handoff](../../infra/evidence/SCRUM-156-163-dev-deploy.md).

SCRUM-80 adds `UpdateAgeThresholdsService` behind `UpdateAgeThresholds`
([RF-CFG-05](../../docs/01_Producto/Requisitos_Trazados/RF_CFG.md)). Only the Super Administrator
may call it; the responsible account is the one Identity returns for the caller's token.

| Variable | Default | Use |
|---|---|---|
| `CONFIG_AGE_DEMO_MIN`, `CONFIG_AGE_DEMO_MAX` | none | inclusive demo range of every age; set both or neither |

The bounds are demo configuration, not an approved policy (DEV uses 1 and 120). Without them every
new update is refused. The docs do not define the following, so it was chosen here:

- At least one age is required. An omitted age keeps the value of revision `expected_version`; the
  first publication (`expected_version` 0) needs all three and registers the parameter.
- `effective_from` is required, may not precede the moment of publication, and must be later than
  the start of the revision it replaces, even if that one is not yet in force.
- A change is a new revision; stored values are never rewritten, so processes that froze a version
  keep it. Consecutive revisions hold the previous value, new value, responsible account
  (`approved_by_ref`) and date (`approved_at`); no operation exposes that history yet.
- Repeating a `command_id` (a UUID) with the same change returns the first result; a different
  change fails with `IDEMPOTENCY_CONFLICT`. The scope is the acting account.

## Notification webhook sender

SCRUM-151 sends committed `ConfigurationRulePublished` events to the n8n webhook of
[the reduced notification flow](../../integration/n8n/README.md), following
[its contract](../../contracts/openapi-webhooks/notify-telegram-v1.openapi.yaml). Synthetic data
only. Evidence: unit, loopback HTTP and Testcontainers tests, and one delivery in DEV recorded in
[the n8n deployment notes](../../integration/n8n/DEPLOY_DEV.md). The DEV deployment sets these
variables only when `NOTIFY_WEBHOOK_URL` is given to `scripts/dev/deploy_dev_service.sh`.

| Variable | Default | Use |
|---|---|---|
| `SUMAK_NOTIFY_WEBHOOK_ENABLED` | `false` | starts the sender |
| `SUMAK_NOTIFY_WEBHOOK_URL` | none | HTTPS URL of `/hooks/v1/notify-telegram`; never logged |
| `SUMAK_NOTIFY_WEBHOOK_CREDENTIAL` | none | secret sent in `X-Sumak-Credential` |
| `SUMAK_NOTIFY_WEBHOOK_HMAC_KEY` | none | different secret that signs the body |

- Enabled with a missing value, a non-HTTPS URL or identical secrets, the service does not start.
  The certificate must be trusted by the JVM; there is no option to skip verification.
- Only the rule `AGE_THRESHOLDS` is sent, and only while the event is at most 5 minutes old. Older
  events are never sent, so enabling the sender does not replay history.
- The sender reads the outbox without changing its Kafka state, and works with the relay off. One
  `idempotency_record` row per event (scope `notify-webhook`, `command_id` = `deliveryId`) claims
  the delivery and stores `IN_PROGRESS`, `SENT`, `FAILED` or `UNKNOWN`.
- Attempts, timeouts and retry classification are those of the n8n README. The terminal reason code
  is stored as `terminal_reason_code` with the terminal state for operational inspection, and is
  logged with the delivery and event ids. It is a fixed code only; it contains no URL, credential,
  payload, chat identifier or remote error text.
- A delivery is claimed once. If the instance stops mid-delivery, it is not resent and the record
  becomes `UNKNOWN` after 6 minutes. A person reconciles `UNKNOWN` against the test chat; to replace
  a delivery known not to have arrived, publish a new revision.

## gRPC adapter

SCRUM-161 serves [`sumak.config.v1.ConfigService`](../../contracts/protobuf/config/v1/config_service.proto)
with the standard gRPC health service. Stubs are generated at build time. No business REST exists.
DEV calls are recorded in [the handoff](../../infra/evidence/SCRUM-156-163-dev-deploy.md).

| Variable | Default | Use |
|---|---|---|
| `CONFIG_GRPC_ENABLED` | `true` | opens the listener (never in the `migration` profile) |
| `CONFIG_GRPC_PORT` | `9090` | listener port |
| `CONFIG_GRPC_SHUTDOWN_GRACE` | `PT10S` | time given to calls in flight |
| `CONFIG_IDENTITY_GRPC_TARGET` | none | Identity gRPC target; without it every call is `UNAVAILABLE` |
| `CONFIG_IDENTITY_GRPC_ALLOW_PLAINTEXT` | `false` | plaintext to Identity instead of TLS |
| `CONFIG_IDENTITY_GRPC_TIMEOUT` | `PT2S` | upper bound of the authorization call |

| Operation | Allowed caller | Behavior |
|---|---|---|
| `Configuration`, `AgeThresholds` | any institutional role | effective-date queries below |
| `GetEffectiveRule` | any institutional role | `as_of` required; `rule_ref` is the revision id |
| `UpdateAgeThresholds` | Super Administrator | publishes a new `AGE_THRESHOLDS` revision (above) |
| `FeatureAvailability` | any institutional role | `UNIMPLEMENTED`: no data source is defined |

Authorization, chosen where the docs are silent:

- The caller sends `authorization: Bearer <access token>`. Config forwards it to Identity
  `MyAdminIdentity` on every call; Identity validates the token and account and returns the active
  roles. Nothing is cached, and any other failure refuses the request.
- Citizen, unknown and unscoped assignments grant nothing. Any institutional scope is accepted,
  because parameters apply to the whole canton and no narrower rule is approved.
- No service credential is defined, so internal callers of `GetEffectiveRule` must propagate a staff
  token; service principals are refused.
- Config does not check the token audience itself; Identity accepts tokens issued for its audience.
- The listener is plaintext. Service-to-service TLS or mTLS is not defined or configured.

Errors carry only a fixed reason in `ErrorInfo` (domain `config.sumak`): `INVALID_ARGUMENT`,
`UNAUTHENTICATED`, `PERMISSION_DENIED`, `NOT_FOUND` (nothing in force), `FAILED_PRECONDITION`
(unusable stored rule, number that a `Struct` cannot carry exactly, reused command id,
`BOUNDS_NOT_CONFIGURED`), `UNIMPLEMENTED`, `UNAVAILABLE` (Identity or database) and `INTERNAL`.
Updates also report `AGE_OUT_OF_BOUNDS`, `INCOMPLETE_FIRST_PUBLICATION` and
`EFFECTIVE_FROM_IN_PAST` as `INVALID_ARGUMENT`, and `ABORTED` for version conflicts. A call whose deadline expired starts no further work; database statements have
no timeout of their own. `GetEffectiveRule` parameters are the members of an integer set, or one
member `value` for the other types.

## Logging

SCRUM-186 applies the [logging standard](../../libs/sumak-logging/README.md) (AGENTS.md, "Logging
standard"). Output is one JSON object per line on stdout, written by `logback.xml` with
`SumakJsonEncoder` (`service=config-svc`).

| Variable | Default | Use |
|---|---|---|
| `APP_VERSION` | `unknown` | `version` field |
| `SUMAK_ENV` | `dev` | `environment` field |
| `SUMAK_LOG_LEVEL` | `INFO` | level of `ec.gob.sumak`; `DEBUG` only for DEV diagnostics |

- `correlation_id` is read from the gRPC metadata `x-correlation-id` (a new UUID when absent or
  malformed), set per call in `ConfigGrpcService`, forwarded to Identity (`MyAdminIdentity`) and to
  the n8n webhook (`X-Correlation-Id`). The outbox relay and the webhook sender open one id per pass.
  Events published to Kafka do not carry it yet.
- Levels: `INFO` operation start/end with `operation` and `duration_ms`; `WARN` handled rejections,
  retries and delivery failures with `error_code`; `ERROR` failures with `error_code`; `DEBUG`
  detail. Application and adapters log through SLF4J; the domain does not log.
- Nothing logs tokens, secrets, webhook URLs, payloads or exception messages (only class names and
  the SQLState). `LoggingArchitectureTest` applies `LoggingArchRules`; `ConfigGrpcServerTest`,
  `OperationLoggingTest` and `WebhookLoggingTest` assert the emitted fields and the absence of
  sensitive data. Metrics and traces are out of scope (SCRUM-189).

## Observability (OpenTelemetry)

SCRUM-192 (covers the intent of SCRUM-189), standard in ADR-0008 and `libs/sumak-observability/README.md`. The service speaks OTLP only; no vendor SDK (ArchUnit: `ObservabilityArchitectureTest`).

| Variable | Default | Meaning |
|---|---|---|
| `OTEL_EXPORTER_OTLP_ENDPOINT` | none | Collector URL. Absent: no export, spans still feed `trace_id`/`span_id` in logs |
| `OTEL_EXPORTER_OTLP_PROTOCOL` | `grpc` | `grpc` or `http/protobuf` |
| `OTEL_TRACES_SAMPLER_ARG` | `1.0` | 100% sampling |
| `OTEL_SERVICE_NAME` | `config-svc` | `service.name` |
| `SUMAK_OBSERVABILITY_MODE` | `standard` | `urna` is a no-op |

Spans: `SERVER` per inbound gRPC call (`sumak.config.v1.ConfigService/<operation>`, parent from `traceparent`), `CLIENT` `notify_webhook_send` (injects `traceparent`; host only, never URL, credential or payload), `PRODUCER` `kafka_publish` (injects `traceparent` into the record headers), and `INTERNAL` `relay_outbox` / `notify_webhook_pass`. Attributes are technical only (rpc method and status code, topic name, outcome); `correlation_id` is added by the shared library. JDBC has no span of its own (no agent or JDBC instrumentation library); its time is inside the enclosing span. Runtime export to a real Collector is `NOT_RUN` until SCRUM-193.

## Authoritative sources

- `docs/00_Gobierno/04_Fuentes_verificadas_y_omisiones.md`
- `docs/03_Microservicios/01_Catalogo.md`
- `docs/03_Microservicios/02_Fichas.md`
- `docs/04_Arquitectura/01_Vistas_y_patrones.md`
- `docs/09_DevOps/01_Monorepo_Gradle.md`
- `docs/10_Datos/config-svc.md`
- `docs/11_Contratos/01_Comunicacion_y_eventos.md`

The local `docs/` directory is the read-only source of truth and is not part of this module.

## Resilience (SCRUM-355, ADR-0003, ADR-0024)

The identity caller check (`ResilientCallerAuthority`, idempotent: retry, breaker, timeout) and the notification webhook (`ResilientNotificationGateway`, not idempotent: breaker and timeout, never retried; an open circuit returns `RETRY_NOT_SENT`, a timeout `RETRY_UNCERTAIN`) are decorators over the existing ports. Properties: `sumak.config.identity.resilience.*` and `sumak.config.notify.webhook.resilience.*` (defaults: 2 attempts, breaker opens after 5 failures for 30 s). `NotificationWebhookService` still owns delivery retries.
