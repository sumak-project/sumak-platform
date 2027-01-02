# Admin BFF

GraphQL backend for the administration client. It exposes
`contracts/graphql/identity-v1.graphqls`, `config-v1.graphqls`,
`notification-v1.graphqls`, `incident-v1.graphqls`, `geo-v1.graphqls`, `budget-v1.graphqls` and `works-v1.graphqls`, `media-v1.graphqls` (packaged at build time, never copied) and calls
`sumak.auth.v1.IdentityService`, `sumak.config.v1.ConfigService` and
`sumak.notification.v1.NotificationService` over gRPC (`contracts/protobuf`). It has no
database, domain rules or business REST, and no dependency on service code.

Each contract is a complete schema, so they are merged at startup
(`ContractSchema`): the identical `schema`, `DateTime` and directive
declarations are kept once (only the schema description of the first file
remains) and each further `Query` and `Mutation` become type extensions. Any other
conflict fails startup.

## Operations

`POST /graphql` with `Authorization: Bearer <access token>`.

| Operation | RPC | Default deadline |
|---|---|---|
| `myAdminIdentity` | `MyAdminIdentity` | 2 s |
| `institutionalUsers` | `InstitutionalUsers` | 2 s |
| `linkInstitutionalUser` | `LinkInstitutionalUser` | 5 s |
| `assignInstitutionalRoles` | `AssignInstitutionalRoles` | 5 s |
| `setInstitutionalUserStatus` | `SetInstitutionalUserStatus` | 5 s |
| `configuration` | `Configuration` | 2 s |
| `ageThresholds` | `AgeThresholds` | 2 s |
| `featureAvailability` | `FeatureAvailability` | 2 s |
| `updateAgeThresholds` | `UpdateAgeThresholds` | 5 s |
| `myTelegramLink` | `GetTelegramLinkStatus` (`LINKED`, `PENDING`, `NOT_LINKED`) | 2 s |
| `createTelegramLink(commandId)` | `CreateTelegramLink` (`deepLink`, `expiresAt`) | 5 s |
| `registerMyDevice(commandId, deviceKey, platform, fcmToken)` | `RegisterDevice` (`REGISTERED`, `UNCHANGED`) | 5 s |
| `revokeMyDevice(deviceKey)` | `RevokeDevice` (`REVOKED`, `NOT_REGISTERED`) | 5 s |

| `reportIncident` | `ReportIncident` | 5 s |
| `incident` | `GetIncident` (owner only) | 2 s |
| `myIncidents` (`first` 1..50) | `MyIncidents` | 2 s |
| `parishes` | `ListParishes` | 2 s |

Citizen operations (SCRUM-339): incident-svc and geo-svc authenticate the BFF with
a service token (`BFF_ADMIN_INCIDENT_GRPC_SERVICE_TOKEN`,
`BFF_ADMIN_GEO_GRPC_SERVICE_TOKEN`); without it they answer `UNAVAILABLE`. The
account is always the verified token `sub`. Calls use `libs/sumak-resilience`:
circuit breaker and one retry on `UNAVAILABLE`; `ReportIncident` is safe to repeat
because it carries `commandId` and `clientOperationId`. They live here as a scoped
exception: the documented mobile BFF (`bff-mobile`) is not implemented. The
citizen `works` query is not exposed yet, because works-svc only lets
institutional roles read.

Media upload operations (SCRUM-375): `createUploadIntent`, `confirmMediaUpload` and
`refreshUploadIntent` call `sumak.media.v1.MediaService` with the forwarded caller token; media-svc
decides the role (a citizen may upload `INCIDENT` evidence only, so `resourceKind` is a one-value
enum). The BFF checks the shape before calling: `sha256` is 64 lowercase hex, `sizeBytes` is 1 to
5242880, `contentType` is `image/jpeg`, `image/png` or `image/webp`, and ids are UUIDs. Create and
confirm are idempotent by `commandId` and refresh repeats safely, so all three share the circuit
breaker and the single retry on `UNAVAILABLE`. The upload target and signed headers are returned to
the client and never logged. The binary goes straight to storage, never through the BFF.
`BFF_ADMIN_MEDIA_GRPC_TARGET` (`localhost:9097`), `BFF_ADMIN_MEDIA_GRPC_QUERY_DEADLINE` and
`BFF_ADMIN_MEDIA_GRPC_COMMAND_DEADLINE`; no service token.

Budget operations (SCRUM-365): `publishedBudgets` and seven commands (`createFiscalYear`,
`createBudgetVersion`, `addFundingSource`, `addBudgetProgram`, `addBudgetLine`,
`publishBudgetVersion`, `closeFiscalYear`) call `sumak.budget.v1.BudgetService` with the caller
token; budget-svc decides role and scope. Every command carries `commandId`, so commands share
the circuit breaker and the single retry on `UNAVAILABLE`. budget-svc has no list query for fiscal
years or versions yet, so none is exposed.

Works operations (SCRUM-368): `works`, `publishWork` and `registerPaymentVoucher` call
`sumak.works.v1.WorksService` with the caller token; works-svc decides role and scope. `publishWork`
is idempotent by `commandId` and `registerPaymentVoucher` by `requestRef`, so both share the circuit
breaker and the single retry on `UNAVAILABLE` with the read. `works` now requires institutional scope
in the contract (the earlier note about the citizen `works` query still holds).

config-svc does not implement `FeatureAvailability` yet (`UNIMPLEMENTED`), so
`featureAvailability` answers `INTERNAL`.

Telegram connection (optional): notification-svc authenticates the BFF with a
service token (`authorization: Bearer <BFF_ADMIN_NOTIFICATION_GRPC_SERVICE_TOKEN>`), never
the user token, and is never given it. The recipient is the verified token `sub`
(must be a UUID, else `VALIDATION_FAILED`); the welcome name is the first word of
`given_name`, else of `name`, else `usuario`, reduced to letters, digits, spaces and
`. , ' -` (max 64). `preferred_username` (a national id) is never read. `commandId` is
the gRPC `command_id`. Without a service token no channel is opened, startup works and
all notification operations answer `UNAVAILABLE`. The service token is never logged. Device operations (FCM web push) use the same recipient rule; the `fcmToken` is forwarded and never logged.

The BFF verifies the token (signature, algorithm allowlist, issuer, audience,
`exp`, `nbf`, access-token type), forwards it as `authorization` metadata and
sets a generated `RequestContext.request_id`. **identity-svc and config-svc
authorize every action**; `@requiresAction` and `@requiresInstitutionalScope` are not enforced
here. All calls of one HTTP request share a 5 s budget. There are no retries except for the
citizen operations below.
After `DEADLINE_EXCEEDED` or `UNAVAILABLE` a command outcome is unknown: replay
it with the same `commandId`.

## Run locally

```bash
./gradlew :platform:bff-admin:bootRun
```

Health: `/health`, `/health/live`, `/health/ready`, `/health/startup` (process
state only; none probes a backend or the OIDC provider).

All gRPC channels balance `round_robin` over the addresses of their target. Use
`dns:///<headless-service>:<port>` to reach every instance. DNS is resolved again
only when connections fail or are closed, so new instances may not receive calls
until then.

| Variable | Default |
|---|---|
| `BFF_ADMIN_PORT` | `8080` (identity-svc also defaults to 8080; change one locally) |
| `BFF_ADMIN_OIDC_ISSUER`, `_AUDIENCE`, `_JWKS_URI` | empty: every token is rejected. A partial set fails startup |
| `BFF_ADMIN_OIDC_ALGORITHMS` | `RS256` (asymmetric only) |
| `BFF_ADMIN_OIDC_CLOCK_SKEW` | `PT30S` (max 2 min) |
| `BFF_ADMIN_OIDC_ALLOW_HTTP_JWKS` | `false` |
| `BFF_ADMIN_IDENTITY_GRPC_TARGET` | `localhost:9090` |
| `BFF_ADMIN_IDENTITY_GRPC_QUERY_DEADLINE` | `PT2S` (max 5 s) |
| `BFF_ADMIN_IDENTITY_GRPC_COMMAND_DEADLINE` | `PT5S` (max 5 s) |
| `BFF_ADMIN_CONFIG_GRPC_TARGET` | `localhost:9091` (config-svc defaults to 9090; set `CONFIG_GRPC_PORT=9091` locally) |
| `BFF_ADMIN_CONFIG_GRPC_QUERY_DEADLINE` | `PT2S` (max 5 s) |
| `BFF_ADMIN_CONFIG_GRPC_COMMAND_DEADLINE` | `PT5S` (max 5 s) |
| `BFF_ADMIN_NOTIFICATION_GRPC_TARGET` | `localhost:9092` |
| `BFF_ADMIN_NOTIFICATION_GRPC_SERVICE_TOKEN` | empty: Telegram operations answer `UNAVAILABLE`. Secret; matches `NOTIFICATION_GRPC_SERVICE_TOKEN` of notification-svc |
| `BFF_ADMIN_NOTIFICATION_GRPC_QUERY_DEADLINE` | `PT2S` (max 5 s) |
| `BFF_ADMIN_NOTIFICATION_GRPC_COMMAND_DEADLINE` | `PT5S` (max 5 s) |
| `BFF_ADMIN_BUDGET_GRPC_TARGET` | `localhost:9095`. budget-svc authorizes with the forwarded caller token; no service token |
| `BFF_ADMIN_BUDGET_GRPC_QUERY_DEADLINE` | `PT2S` (max 5 s) |
| `BFF_ADMIN_BUDGET_GRPC_COMMAND_DEADLINE` | `PT5S` (max 5 s) |
| `BFF_ADMIN_WORKS_GRPC_TARGET` | `localhost:9096`. works-svc authorizes with the forwarded caller token; no service token |
| `BFF_ADMIN_WORKS_GRPC_QUERY_DEADLINE` | `PT2S` (max 5 s) |
| `BFF_ADMIN_WORKS_GRPC_COMMAND_DEADLINE` | `PT5S` (max 5 s) |
| `BFF_ADMIN_GRAPHQL_MAX_DEPTH` | `8` |
| `BFF_ADMIN_GRAPHQL_MAX_COMPLEXITY` | `2000` |
| `BFF_ADMIN_GRAPHQL_MAX_REQUEST_BYTES` | `65536` |
| `BFF_ADMIN_GRAPHQL_INTROSPECTION_ENABLED` | `false` |
| `BFF_ADMIN_CORS_ALLOWED_ORIGINS` | empty: CORS off. Comma-separated exact origins; add the admin web origin (for example `http://localhost:5173`) so the browser can call `POST /graphql` with `Authorization` and `Content-Type` |

## Image

Non-root (UID 10001), port 8080. Build from the repository root; the contracts
are part of the build context:

```bash
docker build -f platform/bff-admin/Dockerfile -t sumak/bff-admin:local .
```

## Errors

Every error carries only a code (`message` and `extensions.code`) and, when
known, its path. Backend text, input values and identifiers are not returned.
All operations are non-null, so a failed response has `data: null`.

| Cause | `extensions.code` |
|---|---|
| Missing or invalid token (no backend call), `UNAUTHENTICATED` | `UNAUTHENTICATED` |
| `PERMISSION_DENIED` | `FORBIDDEN` |
| `NOT_FOUND` | `NOT_FOUND` |
| `INVALID_ARGUMENT`; invalid document, variable, ID, DateTime or page size; limit exceeded | `VALIDATION_FAILED` |
| `ABORTED`, `ALREADY_EXISTS` | `CONFLICT` |
| `FAILED_PRECONDITION` | `PRECONDITION_FAILED` |
| `RESOURCE_EXHAUSTED` | `RATE_LIMITED` |
| `UNAVAILABLE`; OIDC key set unreachable | `UNAVAILABLE` |
| `DEADLINE_EXCEEDED` | `DEADLINE_EXCEEDED` |
| Any other status; a `version` beyond 32-bit `Int`; an unrepresentable value | `INTERNAL` |

## Limits

- Depth 8. Complexity 2000: each operation costs 100, each other field 1, and
  `institutionalUsers` multiplies its selection by `first`. One full page of 100
  fits; two do not. At most 19 minimal aliased operations fit.
- `first` is 1 to 100, the identity-svc bound. `DateTime` needs an offset, years
  0001 to 9999.
- Body over 64 KiB returns HTTP `413`.
- Introspection, GraphiQL and the schema endpoint are off.

## Logging

Structured JSON per the repository logging standard (SCRUM-184/188), through
`libs/sumak-logging` configured in `src/main/resources/logback.xml`:
`timestamp`, `level`, `service=bff-admin`, `version` (`APP_VERSION`),
`environment` (`SUMAK_ENVIRONMENT`, default `dev`), `message`, `correlation_id`,
`operation`, `duration_ms`, `error_code`. Level via `SUMAK_LOG_LEVEL` (default
`INFO`; `DEBUG` adds per-call detail).

- Inbound `x-correlation-id` is kept when well formed, otherwise replaced by a
  UUID; it is echoed in the response header and sent in gRPC metadata to
  identity-svc and config-svc.
- INFO: GraphQL operation start/end and backend channel lifecycle. WARN: handled
  rejections (unauthenticated, forbidden, validation, conflict...). ERROR:
  unexpected failures and backend `UNAVAILABLE`, `DEADLINE_EXCEEDED`, `INTERNAL`,
  with `error_code`.
- Tokens, cedulas, credentials and exception messages are never logged; the
  library sanitizer is the last line of defence, not a license to log them.
- Guards: `LoggingArchitectureTest` (no `System.out`, `printStackTrace`,
  `java.util.logging`) and `LoggingStandardTest`.

## Tracing (SCRUM-192, ADR-0008)

OpenTelemetry through `:libs:sumak-observability`, OTLP only; no vendor SDK.

- Inbound GraphQL: one `SERVER` span per operation, child of the caller
  `traceparent` when valid. Outbound gRPC to identity-svc and config-svc: one
  `CLIENT` span per call; `traceparent` goes in the gRPC metadata. There is no
  JDBC, Kafka or RabbitMQ in this service.
- `trace_id`/`span_id` reach the JSON logs through the MDC; `correlation_id` is
  copied to the spans.
- Span attributes are only `graphql.operation.name`, `rpc.system`,
  `rpc.service`, `rpc.method`, `error_code`, `correlation_id`. Never tokens,
  variables, response data or exception messages.
- Environment: `OTEL_EXPORTER_OTLP_ENDPOINT` (absent: spans exist for log
  correlation only, nothing is exported), `OTEL_EXPORTER_OTLP_PROTOCOL`,
  `OTEL_TRACES_SAMPLER_ARG` (default `1.0`, 100%), `OTEL_SERVICE_NAME`,
  `APP_VERSION`, `SUMAK_ENV` or `SUMAK_ENVIRONMENT`.
- Guards: `ObservabilityArchitectureTest`, `TracingTest` (in-memory exporter).
  Runtime against a real Collector is `NOT_RUN` (SCRUM-193).

## Incident media references (SCRUM-376)

`ReportIncidentInput.mediaIds` (optional, at most 5 distinct UUIDs) is passed through to
incident-svc as `media_ids`; `Incident.mediaIds` returns them (empty list when none). The BFF checks
only the UUID shape; the count limit, duplicates and idempotency belong to incident-svc. Ownership of
the media is not verified anywhere yet (open gap).

## Limitations

- Bearer tokens only; the cookie session (and with it CSRF protection) is
  deferred.
- The gRPC channels are plaintext, so the token is readable on those network
  paths. They must stay inside a trusted network until TLS or mTLS is added.
- The gRPC response has no per-edge cursor. Resume a listing from
  `pageInfo.endCursor` only. The last `edges.cursor` equals it; the others are
  `-`, which identity-svc rejects. A per-user cursor needs an additive protobuf
  change.
- Mutations in one document run serially. If a later one fails, `data` is null
  although earlier ones were applied; send one mutation per request.
- Persisted operations, rate limiting and metrics are not implemented.
- The image is built locally only: not published or deployed. Runtime against
  real identity-svc, config-svc and OIDC provider: `NOT_RUN`.

## Validation

```bash
./gradlew :platform:bff-admin:check
python3 -m unittest discover -s tests -v
```

Component tests run over HTTP against loopback fake gRPC servers and an issuer
with tokens signed by a key generated at runtime. Synthetic data only.

## Voting content (SCRUM-438)

`voting-v1.graphqls` exposes the content of the citizen vote flow: queries `votingProcesses(status)` and
`votingProcess(id)` (any authenticated caller reads OPEN and CLOSED processes with only their enabled options; DRAFT needs a
voting administrator) and the mutations `createVotingProcess`, `updateVotingProcess`, `addVotingOption`,
`updateVotingOption`, `openVotingProcess`, `closeVotingProcess`. vote-eligibility-svc only trusts a service credential
(`BFF_ADMIN_VOTING_GRPC_SERVICE_TOKEN`, empty means every voting operation answers `UNAVAILABLE`), so `VotingAdminGate`
checks the caller itself: identity-svc must report the super administrator or the social communication and citizen
participation role with `GLOBAL` scope, otherwise `FORBIDDEN` before any backend call. Casting a vote is not part of this
contract.

## Engagement content: news (SCRUM-440)

`engagement-v1.graphqls` exposes the administrator-authored news of the citizen app. Any authenticated caller reads
PUBLISHED news with `news(pageSize, pageToken)` and `newsArticle(id)` (they use the published-only RPCs, so a draft or archived
article is never returned). `managedNews(status, pageSize, pageToken)`, `managedNewsArticle(id)` and the mutations `createNews`,
`updateNews`, `publishNews`, `archiveNews` first pass `EngagementAdminGate` (super administrator or social communication and
citizen participation role with GLOBAL scope, as identity-svc reports them) because engagement-svc only trusts the service
credential `BFF_ADMIN_ENGAGEMENT_GRPC_SERVICE_TOKEN` (empty: every news operation answers `UNAVAILABLE`). Spanish text is required
and Kichwa optional per field. Parity with `engagement_service.proto` is enforced by `EngagementContractParityTest`.
