# Identity service

Rule-to-test traceability: [TEST_TRACEABILITY.md](TEST_TRACEABILITY.md).

## Architecture boundaries

The service owns institutional identity and scoped authorization persistence.
It must not import another service's domain, persistence, or JPA types.
Cross-service collaboration uses versioned contracts.

`HexagonalArchitectureTest` enforces this on the production classes:

- domain and application are free of outer layers, frameworks, transport,
  persistence, logging and metrics libraries; packages have no cycles;
- Protobuf and contract classes stay in the gRPC adapter, JOSE in OIDC, Kafka in
  messaging and `java.sql` in persistence; wiring may also use the gRPC runtime,
  Spring Security and `javax.sql`;
- adapters depend on each other only through telemetry (wiring excepted), and
  nothing outside wiring and bootstrap depends on them;
- no other SUMAK module (contracts excepted), JPA, business REST or MVC
  controller.

The same rules must fail on the classes in the test package
`architecture/fixtures`. The JPA rule has no fixture because no JPA library is on
the classpath.

```bash
./gradlew :services:identity-svc:test --tests '*HexagonalArchitectureTest'
./gradlew :services:identity-svc:architectureBoundaryCheck
```

The second command rejects Gradle project dependencies between modules.

## DEV deployment

Image: `services/identity-svc/Dockerfile` (glibc builder for the gRPC code
generator, non-root runtime). `scripts/dev/deploy_dev_service.sh identity
<digest>` runs Flyway in a one-off Job as `identity_migration` (`SET ROLE
identity_owner`) and installs the chart with `config/dev/identity-svc-values.yaml`.
The service runs with `SPRING_FLYWAY_ENABLED=false` and `identity_runtime`.
When `deploy_dev_platform.sh` has installed the demo Keycloak and Kafka, the
script also sets the OIDC, administration client and outbox relay variables.
Evidence: [DEV deploy handoff](../../infra/evidence/SCRUM-156-163-dev-deploy.md).
The manual GitHub deployment workflow defaults to the reviewed in-VPC
self-hosted runner because the DEV EKS API is private. Select `identity-svc`
and supply an approved digest; GitHub workflow execution remains `NOT_RUN` for
this repository change.

## Run locally

Use synthetic data only. The service needs a PostgreSQL 16 database and three
environment variables; there are no defaults and no credentials in source.

| Variable | Content |
|---|---|
| `IDENTITY_DB_URL` | JDBC URL, `jdbc:postgresql://<host>:<port>/sumak_identity` |
| `IDENTITY_DB_USERNAME` | database user |
| `IDENTITY_DB_PASSWORD` | database password (from a secret reference when deployed) |

```bash
./gradlew :services:identity-svc:bootRun
```

Flyway applies `db/migration` at startup with the datasource credentials.
Separate migration credentials can be set with `SPRING_FLYWAY_USER` and
`SPRING_FLYWAY_PASSWORD`.

| Endpoint (port 8080) | Behavior |
|---|---|
| `/health/live` | process only, no dependencies |
| `/health/ready` | readiness state and database; `503` without the database |
| `/health/startup` | process only |
| `/version` | build information |

The service exposes no business REST API. Startup fails if the database is
unreachable, so the orchestrator restarts it.

## OCI image

Build from the repository root:

```bash
docker build -f services/identity-svc/Dockerfile -t sumak/identity-svc:local .
```

For a hardened local run, use only a synthetic PostgreSQL database and provide
the database variables through the environment. The runtime must remain UID/GID
`10001:10001`, with a read-only root filesystem and a writable `/tmp` tmpfs:

```bash
docker run --rm --read-only --tmpfs /tmp:rw,noexec,nosuid,size=64m \
  --user 10001:10001 --cap-drop ALL --security-opt no-new-privileges \
  -p 8080:8080 \
  -e IDENTITY_DB_URL=jdbc:postgresql://host.docker.internal:5432/sumak_identity \
  -e IDENTITY_DB_USERNAME=identity_runtime \
  -e IDENTITY_DB_PASSWORD='<synthetic-password>' \
  sumak/identity-svc:local
```

Check `/health/live`, `/health/ready`, and `/health/startup` after startup.
See [SCRUM-153 image evidence](../../infra/evidence/SCRUM-153-identity-image.md)
for the executed local command record and limitations.

## Database migrations

| Version | Content |
|---|---|
| V1 | owned tables, core constraints and role seed |
| V2 | scoped idempotency records |
| V3 | documented column lengths and indexes; outbox delivery columns and uniqueness; inbox producer key, digest and status |

Applied migrations are never edited. Recovery is roll-forward: ship a new
compensating `V<n>` migration; `flyway undo` is not assumed. V3 changes the
inbox primary key and rewrites column types, so it fails on values longer than
the documented lengths and takes table locks.

V3 backfills existing outbox rows with `identity_account` / `KAFKA` and existing
inbox rows with producer `legacy` and an all-zero digest. Published or processed
rows get state `PUBLISHED` / `PROCESSED`; the data model only defines the
`PENDING` and `RECEIVED` defaults. No inbox consumer exists yet.

Accepted differences from `docs/10_Datos/identity-svc.md`:

| Documented | Implemented | Reason |
|---|---|---|
| `outbox_event.event_id` | `id` | renaming breaks the existing adapter |
| `row_version` default 1 | column default 0 | new accounts are inserted with version 1 |
| `aggregate_version > 0` | `>= 0` | V1 constraint kept; the application writes versions from 1 |
| `granted_by_ref` uuid | `TEXT` | the domain models it as a string |
| idempotency without `account_id`, `result` | both kept, nullable | used by the receipt adapter |

## Account status (RF-AUTH-14)

`SetInstitutionalUserStatusService` is the application use case behind
`setInstitutionalUserStatus`. The gRPC adapter calls it; no GraphQL adapter exists.

| Requested | Current | Security event | Kafka fact (outbox) |
|---|---|---|---|
| `ACTIVE` | `PENDING` | `ACCOUNT_ACTIVATED` | none |
| `SUSPENDED` | `ACTIVE` | `ACCOUNT_SUSPENDED` | `AccountSuspended` |
| `ACTIVE` | `SUSPENDED` | `ACCOUNT_REACTIVATED` | none |

Every other transition is rejected. The actor must be an active account holding
an active `SUPER_ADMINISTRATOR` assignment; the adapter must take the actor from
the authenticated principal. The account change, security event, outbox row and
idempotency record commit in one transaction. Idempotency is scoped per actor.

Choices made where the documentation is silent, pending review:

- the reason is a code (`[A-Z][A-Z0-9_]{0,47}`); no catalog is defined;
- `authorizationVersion` carries the account version;
- any `SUPER_ADMINISTRATOR` scope is accepted; no global scope is defined;
- reactivation and activation publish no fact because none is defined, so
  consumers do not learn about them;
- the actor is not a column of `identity_security_event`; it is traceable only
  through `idempotency_record.scope_key`;
- denied attempts are not recorded;
- self-suspension and suspension of the last administrator are not prevented.

## Staff pre-registration (SCRUM-244)

`ImportPreRegisteredStaffService` reads the national identifiers from the GAD staff registry (port `StaffRegistry`, adapter `JdbcGadStaffRegistry`, read-only connection, a database identity does not own) and creates one `PRE_REGISTERED` account per new person. Rules:

- The cédula is never stored or logged: the link keeps `gad:` + HMAC-SHA256(key, cédula); the key is `sumak.identity.gad.reference-key` (secret outside local).
- Idempotent: a known reference is skipped; the account id derives from the reference. Counts only are logged.
- `PRE_REGISTERED` accounts have no OIDC issuer/subject (migration V4 relaxes the columns only for that status), hold no roles and cannot authenticate; activation happens at the first login (SCRUM-245, below).
- Enabled only when `sumak.identity.gad.url` (+ `username`, `password`, `reference-key`) is set; runs at startup when `sumak.identity.gad.import-on-start=true`. A registry outage is logged and does not stop the service.
- Contracts: `PRE_REGISTERED = 4` added to `InstitutionalUserStatus` (additive; proto and GraphQL). Names are not copied: an admin list shows the status but not the person's name yet (open point for the admin-listing ticket).

## Role assignments and institutional reads (RF-AUTH-12..16)

| Use case | Contract operation | Caller |
|---|---|---|
| `AssignInstitutionalRolesService` | `assignInstitutionalRoles` | active Super Administrator |
| `MyAdminIdentityService` | `myAdminIdentity` | any active staff account |
| `ListInstitutionalUsersService` | `institutionalUsers` | active Super Administrator |

The gRPC adapter calls them and takes the actor from
the authenticated principal. An assignment replaces every unrevoked role of an
active staff account; an empty list revokes all. `CITIZEN`, duplicates, ended
periods, unknown scopes and stale versions are rejected. The change, security
event (`ROLE_ASSIGNMENT_REPLACED`), `RoleAssignmentChanged` outbox row and
idempotency record commit in one transaction.

Decided for Sprint 1 (2026-11-28, user):

- scope text is `GLOBAL` or `GEO:<ref>`, `BUDG:<ref>`, `WORKS:<ref>` (at most 120
  characters);
- `effectiveActions` lists only the identity management actions of the GraphQL
  contract, only for the Super Administrator; other roles get none;
- no incompatible-role policy is applied; it remains pending approval.

Choices made where the documentation is silent, pending review:

- one fact per account version: when several scopes are affected,
  `affectedScopeRef` is `GLOBAL`;
- at most 50 assignments per command and 100 accounts per page;
- backdated `validFrom` is accepted; a replaced assignment that had not started
  is revoked as of its start;
- any Super Administrator scope may administer any account, including itself;
  removing the last administrator is not prevented;
- the page cursor is bound to actor and filters but not signed;
- denied attempts are not recorded.

## Institutional subject linking (RF-AUTH-18)

`LinkInstitutionalUserService` backs `linkInstitutionalUser`, called by the gRPC
adapter. The actor must be an active Super Administrator. It creates
a local `PENDING` staff account, its initial role, the `identity_person_link`
row, an `IDENTITY_LINKED` security event, the `IdentityLinked` outbox row and
the idempotency record in one transaction. It never creates a directory user.
The role has no effect until the account is activated (see "Account status").

The subject is proven through the `StaffDirectory` port, which supplies
`staff_directory_ref`, `proof_ref`, `method` and `verified_at`. Two adapters exist:
`UnavailableStaffDirectory` (default, rejects every subject, fail closed) and
`LdapStaffDirectory` (SCRUM-205), enabled only when
`sumak.identity.directory.ldap.url` is set. No real AD, LDAPS chain or service
account is approved yet (`pendiente`, GAD); the LDAP adapter is verified only
against an OpenLDAP Testcontainers stand-in and the local Samba AD.

### LDAP staff directory (SCRUM-205)

- Read-only: one simple bind per lookup, connect/read timeouts
  (`...ldap.timeout`, default `PT3S`), never writes. `ldap://` is accepted only
  with `...ldap.allow-plain=true` (local stack); everything else needs `ldaps://`.
- The subject is the Keycloak federated id `f:<component>:<directory id>` (realm
  with *Import Users* off, see `infra/local/keycloak/sumak-dev-realm.json`); the
  directory id is matched against `...ldap.uuid-attribute` (`entryUUID`).
  Non-federated subjects are not proven.
- Proof is refused (fail closed, WARN, no sensitive data logged) when the entry
  is missing, disabled (`...ldap.disabled-attribute`=`employeeType`,
  `...ldap.disabled-value`=`disabled`), in no approved group, or the directory
  fails (ERROR `DIRECTORY_UNAVAILABLE`).
- Approved groups come from the versioned `config/approved-groups.properties`
  (`<group cn>=<InstitutionalRole>`); unknown groups grant nothing (WARN). The
  file path is `...ldap.approved-groups-file`. Group names are synthetic until
  GAD supplies the real ones.
- Settings: `url`, `allow-plain`, `bind-dn`, `bind-password` (from the
  environment, never committed), `user-base-dn`, `group-base-dn`.
- Local run: `infra/local/compose.yaml` profile `identity` starts a Samba AD DC
  (service `ad`, LDAPS with a self-signed certificate) and Keycloak with an
  LDAP federation of vendor `ad` imported as code. The `ad` seed adds 30
  synthetic staff (`sAMAccountName`/`employeeID` = national id `99xxxxxxxx`) with
  the local-only `STAFF_INITIAL_PASSWORD` and `pwdLastSet=0`; Keycloak
  (federation `WRITABLE`) forces `UPDATE_PASSWORD` at first login, then identity-svc
  activates the `PRE_REGISTERED` account (SCRUM-245). See `infra/local/README.md`.

Not done (`NOT_RUN`/`pendiente`): real AD/LDAPS/AD FS/Entra, MFA modality, and
restricting Keycloak login to approved groups at the provider (the approved-group
check currently happens in identity-svc when linking, not at Keycloak login).

Choices made where the documentation is silent, pending review:

- `proof_ref` and `method` are not in the contract; the directory adapter owns
  them and clients cannot supply them;
- `expectedVersion` must be 0 because linking creates the account;
- `CITIZEN` is rejected as initial role;
- the initial assignment starts now and has no end;
- an already linked identity or directory reference is rejected, as is an
  unproven subject; denied attempts are not recorded;
- a linked account is created at version 1, the envelope schema minimum.

## Outbox events and relay (SCRUM-71)

`IdentityLinked`, `RoleAssignmentChanged` and `AccountSuspended` are stored in
the state change transaction. Each payload carries the envelope fields (`eventId`,
`occurredAt`, `aggregateId`, `aggregateVersion`) and the fields of
[the event contract](../../contracts/events/identity-v1.asyncapi.yaml), with no
issuer, subject or directory reference. A relay sends them to Kafka. Evidence is
local (unit and Testcontainers tests); no DEV broker exists, so delivery in AWS
is `BLOCKED` and runtime `NOT_RUN`.

| Variable | Default | Use |
|---|---|---|
| `IDENTITY_OUTBOX_RELAY_ENABLED` | `false` | starts the relay; while off, events stay `PENDING` |
| `IDENTITY_KAFKA_BOOTSTRAP_SERVERS` | none | required when the relay is enabled |

- Topics `sumak.identity.identity-linked.v1`,
  `sumak.identity.role-assignment-changed.v1` and
  `sumak.identity.account-suspended.v1`; key `accountRef`.
- Delivery is at least once. A row becomes `PUBLISHED` only after the broker
  acknowledges it (`acks=all`, idempotent producer). Retries keep the same
  `eventId`, with a delay doubling from 1 s to 60 s and no attempt limit.
- Instances lease rows (`SKIP LOCKED`, 2 min lease). Only the lowest pending
  version of an account is eligible, so a failing event holds back later events
  of that account. An expired lease can cause a duplicate; consumers deduplicate
  by `eventId`.

Choices made where the documentation is silent or conflicting, pending review:

- the key is `accountRef`; the event matrix names `subjectRef` for
  `IdentityLinked`, which is not sent;
- the message holds only the frozen v1 contract fields; the common envelope
  fields of the communication document (`eventType`, `producer`, `environment`
  and others) are not in that contract;
- pending rows written before this change lack the envelope and would be
  relayed as they are; no environment holds such rows;
- not covered: Kafka TLS, authentication and ACLs, an environment topic prefix,
  dead-letter quarantine, outbox metrics and purge.

## Observability (SCRUM-70)

### Logging (SCRUM-185, AGENTS.md "Logging standard")

Console output is one JSON object per line, written by the shared
`ec.gob.sumak.logging.SumakJsonEncoder` configured in
`src/main/resources/logback.xml` (library: `libs/sumak-logging`, see its README).
Call sites use SLF4J only; `System.out`, `printStackTrace` and `java.util.logging`
are rejected by ArchUnit (`LoggingArchitectureTest`, `SubjectLinkDenialTest`).

| Setting | Default | Effect |
|---|---|---|
| `SUMAK_ENVIRONMENT` (then `SUMAK_ENV`) | `dev` | `environment` field |
| `APP_VERSION` | `unknown` | `version` field |
| `SUMAK_LOG_LEVEL` | `INFO` | level of `ec.gob.sumak` and `identity.*` loggers; `DEBUG` adds diagnostic detail |

| Log field | Source |
|---|---|
| `timestamp` (UTC ISO-8601), `level`, `message` | log event; the message is sanitized and exceptions are reduced to class names |
| `service`, `version`, `environment` | `logback.xml` |
| `correlation_id` | MDC, set by `CorrelationIdInterceptor` per gRPC call and per outbox relay batch |
| `trace_id`, `span_id` | MDC (`traceId`, `spanId`) from Micrometer tracing |
| `operation`, `duration_ms`, `error_code` | SLF4J key-values; format-checked by the encoder |

Any other MDC entry or key-value (for example `reason`) is dropped. Levels:
`DEBUG` call and lease detail; `INFO` operation completion, server and relay
lifecycle; `WARN` handled rejections (denied, unauthenticated, conflicts,
retries, deadlines); `ERROR` failures with an `error_code`
(`INTERNAL`, `OUTBOX_STORE_FAILED`, `OIDC_PROVIDER_UNAVAILABLE`, ...).

Correlation: the gRPC interceptor reads `x-correlation-id` (8-64 chars of
`[A-Za-z0-9._-]`), otherwise generates a UUID, returns it in the response headers
and restores the MDC after every callback. Not covered: the actuator HTTP
endpoints are not correlated (no business logs; `org.springframework.web` is
forbidden by the hexagonal rules), and Kafka messages do not carry the id yet.

Never logged: access tokens, subjects, issuers, cedula, credentials, keys, event
payloads, SQL messages (only exception class names). Logging stays in the
infrastructure adapters; `domain` and `application` use no logger (the
`IdentityOperationTelemetry` port logs operation start and completion). The
sanitizer no longer masks e-mail addresses or `subject=` pairs that the former
service formatter caught; they are protected by never being passed to a logger and
by the encoder dropping exception messages. Technical logs never replace the
business audit records (`identity_security_event`).

| Signal | Labels or attributes |
|---|---|
| timer and span `identity.operation` | `operation`, `outcome`, `error_code`, `error` |
| log `identity.operation` (INFO, WARN, ERROR; start at DEBUG) | `operation`, `error_code`, `duration_ms` (`outcome` only in metrics and spans) |
| counter `identity.authentication.failures`; WARN log | `reason` (counter only), `error_code` |

`operation` is one of the five use cases above. `error_code` is a value of
`IdentityErrorCode`, so link, role and status failures are told apart without
identifiers. The failure object is never attached to the span.

Limits:

- no exporter, collector, metrics endpoint, retention or alert threshold is
  configured, so metrics and spans stay in process;
- the gRPC adapter does not extract the incoming trace context;
- `AuthenticationFailureTelemetry` is fed by `AuthenticateCallerService`, which
  the gRPC adapter calls;
- redaction is pattern based and cannot recognise an arbitrary subject or name
  in free text: never put one in a log message;
- the `event_id` and `aggregate_version` log fields of the observability
  document are not emitted.

## Access-token validation (RF-AUTH-18, SCRUM-63)

`AuthenticateCallerService` turns an access token into the internal account id and
channel. `IdentityProvider` is the replaceable port; `OidcIdentityProvider` is
its OIDC adapter. Sources: `docs/08_Seguridad/01_Identidad_y_privacidad.md` and
`docs/10_Datos/identity-svc.md`.

| Variable | Meaning | Default |
|---|---|---|
| `IDENTITY_OIDC_ISSUER` | exact `iss` value of the environment | empty |
| `IDENTITY_OIDC_AUDIENCE` | value that `aud` must contain | empty |
| `IDENTITY_OIDC_JWKS_URI` | provider key set URL | empty |
| `IDENTITY_OIDC_ALGORITHMS` | comma-separated asymmetric allowlist | `RS256` |
| `IDENTITY_OIDC_CLOCK_SKEW` | tolerance for `exp` and `nbf`, at most 2 minutes | `PT30S` |
| `IDENTITY_OIDC_ALLOW_HTTP_JWKS` | permit a plain HTTP key set inside a cluster | `false` |

With the first three empty the service starts and rejects every token. Setting
only some of them fails startup.

A token is accepted only if the signature, algorithm, issuer, audience, expiry,
not-before (when present) and subject are valid, and it is an access token:
header `typ=at+jwt` or claim `typ=Bearer` (Keycloak). The `(issuer, subject)`
pair must match an `ACTIVE` account; accounts are never created here and token
roles are ignored.

| Rejection reason | Case |
|---|---|
| `MISSING_CREDENTIALS` | no token |
| `INVALID_CREDENTIALS` | malformed, oversized, ID token, wrong signature, algorithm or environment |
| `EXPIRED_CREDENTIALS` | otherwise valid but expired |
| `ACCOUNT_NOT_AUTHORIZED` | unknown, pending or suspended account |
| `PROVIDER_UNAVAILABLE` | not configured, or the key set cannot be read |

Key set reloads are rate limited. A token whose key id is absent from the cached
key set stays `INVALID_CREDENTIALS` when a reload is refused and the latest fetch
succeeded; if that fetch failed, it is `PROVIDER_UNAVAILABLE`.

Demo decision: one Keycloak issuer per environment with synthetic users. No
issuer is deployed yet.

Limits: no GraphQL adapter exists; the channel rule of
RF-AUTH-13 is not checked against the token client.

## Session revocation and logout (RF-AUTH-17, SCRUM-62)

Account status and role assignments are read from the database on every request,
so a suspended account or a revoked role is denied on the next request even with
an unexpired token. Tokens carry no `authorizationVersion`; consumers get it in
the `AccountSuspended` and `RoleAssignmentChanged` facts.

A suspension or any role change also ends the subject's provider sessions through
the `IdentityProviderSessions` port, after the local change has committed. If the
provider does not confirm, the command fails with
`ProviderSessionTerminationException` (log code `SESSION_TERMINATION_FAILED`):
local access stays revoked, and repeating the command with the same `commandId`
retries only the termination. There is no automatic retry. A replayed command
ends the sessions again, even if the account changed afterwards.

The adapter calls the Keycloak administration API
(`POST <realm-url>/users/<subject>/logout`) with the client credentials grant.
The client needs permission to manage users of the realm; keep its secret in the
environment's secret store.

| Variable | Meaning | Default |
|---|---|---|
| `IDENTITY_OIDC_ADMIN_REALM_URL` | `https://<host>/admin/realms/<realm>` | empty |
| `IDENTITY_OIDC_ADMIN_TOKEN_URI` | token endpoint of the realm | empty |
| `IDENTITY_OIDC_ADMIN_CLIENT_ID` | confidential client | empty |
| `IDENTITY_OIDC_ADMIN_CLIENT_SECRET` | its secret | empty |
| `IDENTITY_OIDC_ADMIN_ALLOW_HTTP` | permit plain HTTP inside a cluster | `false` |

With the four values empty, suspensions and role changes commit locally and then
fail as above. Setting only some of them, or leaving the issuer empty, fails
startup.

Explicit logout is the standard OIDC logout between the client and Keycloak: the
client ends the session at the provider and deletes its tokens. The service has
no logout operation and stores no token or session. Limits:

- after logout, an access token already issued is accepted until it expires, so
  keep its lifetime short at the provider;
- the inactivity period of RF-AUTH-17 is a provider session setting; no value is
  approved;
- closing realtime connections belongs to `realtime-gateway`;
- no provider is deployed, so termination has not run against a real Keycloak.

## Contract and OIDC compatibility tests

| Concern | Evidence |
|---|---|
| Token validation: valid, invalid, expired, rejected, provider unavailable | `AccessTokenValidationTest`, `AuthenticateCallerServiceTest`, `OidcConfigurationTest` |
| gRPC behaviour | `IdentityGrpcServerTest` |
| Every contract RPC implemented; role and status enums equal to the domain | `IdentityGrpcContractTest` |
| Event type to topic map equals the AsyncAPI messages, addresses and `send` operations | `KafkaEventPublisherContractTest` |
| Outbox payloads match the AsyncAPI schemas | `IdentityOutboxFactsIT` (Docker) |
| BFF serves the versioned GraphQL file and only its operations | `bff-admin` `LimitsAndSurfaceTest` |
| GraphQL and Protobuf fields, scalar kinds, lists and enums agree | `bff-admin` `ProtobufParityTest`, which lists its exceptions |

```bash
./gradlew :services:identity-svc:check :platform:bff-admin:check
python3 -m unittest tests.test_identity_contract_design
python3 -m unittest discover -s tests
```

Limits:

- tokens come from a local test issuer; nothing ran against a real provider;
- the official contract compilers run only in CI when contracts change;
- breaking-change detection and contract lint are `NOT_RUN`;
- Gradle does not declare the AsyncAPI file as a test input; after editing only
  that file, add `--rerun-tasks` locally.

## PostgreSQL integration evidence

Identity database integration tests use Testcontainers with
`postgres:16-alpine` and execute Flyway migrations against a real PostgreSQL
instance. Run them separately from unit tests:

```bash
./gradlew :services:identity-svc:integrationTest --no-daemon
```

The task discovers only `**/*IT.class`. Current scenarios cover:

- migration of an empty database and the upgrade of a populated V2 database;
- database constraints, idempotency and outbox atomicity with rollback, and
  optimistic concurrency with two clients;
- the account, role assignment, account status, staff link, OIDC lookup and
  outbox relay repositories;
- role isolation: `identity_runtime` runs no DDL and cannot assume
  `identity_owner`; the Identity roles cannot connect to `sumak_config`, and
  `config_runtime` cannot connect to `sumak_identity`;
- Kafka delivery against a single-node `apache/kafka:4.1.1` container.

Roles come from the DEV `bootstrap.sql` in a throwaway container. Its default
privileges also give `identity_runtime` data access (no DDL) to
`flyway_schema_history`; no test claims otherwise.

For commit-bound evidence, run:

```bash
python3 scripts/ci/run_identity_integration_gate.py \
  --root . \
  --source-sha <40-character-git-sha> \
  --evidence <output-json>
```

The runner executes the Identity and the Config `integrationTest` commands and
reports one component per service. It reports `PASS` only when both commands
exit with status 0, and `FAIL` otherwise. It does not pass `--rerun-tasks`, so
on a workspace with earlier results Gradle may report the task `UP-TO-DATE`;
use a clean checkout for evidence. Identity has no RabbitMQ adapter and no
RabbitMQ integration is tested. The runner result is not a promotion approval.

## gRPC adapter

`IdentityGrpcService` serves `sumak.auth.v1.IdentityService`
(`contracts/protobuf/identity/v1/identity_service.proto`, unchanged). Stubs are
generated at build time with the protobuf and gRPC versions managed by Spring
Boot and are not committed.

| Variable | Default | Meaning |
|---|---|---|
| `IDENTITY_GRPC_ENABLED` | `true` | start the server |
| `IDENTITY_GRPC_PORT` | `9090` | listening port |
| `IDENTITY_GRPC_SHUTDOWN_GRACE` | `PT10S` | wait for calls in flight on shutdown |

Calls carry the access token in the `authorization: Bearer <token>` metadata
entry. The actor is always derived from it, and each use case authorizes the
action. `grpc.health.v1.Health` is served without a token on the same port.

Failures carry `google.rpc.ErrorInfo` (domain `identity.sumak`); the status
message equals the reason and never contains exception text or identifiers.

| Status | Reason |
|---|---|
| `UNAUTHENTICATED` | `UNAUTHENTICATED` |
| `UNAVAILABLE` | `AUTHENTICATION_UNAVAILABLE`, `SESSION_TERMINATION_FAILED` |
| `PERMISSION_DENIED` | `AUTHORIZATION_DENIED` |
| `NOT_FOUND` | `ACCOUNT_NOT_FOUND` |
| `INVALID_ARGUMENT` | `INVALID_REQUEST` |
| `ABORTED` | `VERSION_CONFLICT` |
| `ALREADY_EXISTS` | `IDENTITY_ALREADY_LINKED` |
| `FAILED_PRECONDITION` | `IDEMPOTENCY_CONFLICT`, `SUBJECT_NOT_PROVISIONED`, `INVALID_STATE` |
| `INTERNAL` | `INTERNAL` |

A call whose deadline expired or was cancelled does not start the use case,
including when that happens during authentication. Work already started is not
interrupted. `SetInstitutionalUserStatus` returns the unrevoked roles of the
account; a replay returns the original status and version with the roles
recorded at replay time.

Limits: the listener is plaintext (no TLS/mTLS or service credential), health
does not reflect database readiness, `request_id` is not logged, incoming trace
context is not extracted, and inbound messages are limited to 64 KiB.

## Distributed tracing (SCRUM-192, ADR-0008)

Spans use the shared `:libs:sumak-observability` (OTLP only, no vendor SDK). `ObservabilityConfiguration` builds the single OpenTelemetry instance and exposes it as the `OpenTelemetry` bean, so Spring's Micrometer bridge (use-case observations) reuses it instead of creating a second SDK.

| Span | Kind | Where |
|---|---|---|
| `<package.Service>/<Method>` | SERVER | `TracingInterceptor`; continues the caller's `traceparent`, sets MDC `trace_id`/`span_id` |
| `identity.operation` observations | INTERNAL | `ObservedIdentityOperationTelemetry` via Micrometer bridge |
| `identity.db.transaction` | CLIENT | `JdbcIdentityTransaction` (no SQL text) |
| `<topic> publish` | PRODUCER | `KafkaEventPublisher`; `traceparent` goes in the record header, not the payload |

Environment (code defaults; no deploy config here): `OTEL_EXPORTER_OTLP_ENDPOINT` (absent = no exporter, spans still correlate logs), `OTEL_EXPORTER_OTLP_PROTOCOL` (`grpc` default, or `http/protobuf`), `OTEL_TRACES_SAMPLER_ARG` (default `1.0`, 100%), `APP_VERSION`, `SUMAK_ENVIRONMENT`/`SUMAK_ENV`. Only the failure class name is recorded on errors; headers, messages, SQL and payloads never become span attributes. Runtime export to a real Collector is `NOT_RUN` until SCRUM-193.

## Event contract gap check (SCRUM-205, resolved in SCRUM-227, 2026-12-06)

Compared the emitted `IdentityLinked`, `RoleAssignmentChanged` and `AccountSuspended`
with the AsyncAPI package (`kafka.asyncapi.json`, `schemas/events/*`; verbatim copies in
`src/test/resources/contracts/asyncapi/`). Decisions and trade-offs: `architecture/decisions/ADR-0011-identity-event-contract-alignment.md`.
Evidence: `AsyncApiContractTest`, `KafkaEventPublisherContractTest`, `IdentityOutboxFactsIT`
(the real use cases are validated against the three JSON schemas) and `IdentityOutboxKafkaIT`.

| Item | Final verdict | Where |
| --- | --- | --- |
| Envelope (`producer`, `aggregateType`, `aggregateRef`, `environment`, `audience`, `eventType`, `schemaVersion`) | FIXED: contract envelope with nested `payload`, no `aggregateId` | `JdbcIdentityEventOutbox` |
| Topic | FIXED: `{environment}.sumak.identity.restricted.v1` | `KafkaEventPublisher`, `EventEnvironment` |
| `IdentityLinked.channel` | DECIDED: `STAFF` is emitted as `ADMIN_WEB` (domain keeps `STAFF`) | `LinkInstitutionalUserService` |
| `RoleAssignmentChanged.affectedScopeRef` | DECIDED: uuid of a single uuid scope, otherwise the nil uuid sentinel for GLOBAL or several scopes | `AssignInstitutionalRolesService` |
| `version` / `authorizationVersion` | FIXED: strings | the three use-case services |
| Kafka key | MATCH (`accountRef`); `docs/11_Contratos/05_...` line 11 (`subjectRef`) is a documentation conflict, correction proposed to the user, `docs/` untouched | `JdbcOutboxStore` |
| Reactivation event | `pendiente`: not defined by the contract; owner is the contract owner with identity-svc; security log only | `SetInstitutionalUserStatusService` |
| `traceparent` Kafka header | DECIDED: kept as a header (ADR-0008); contract documentation addition proposed, not made | `KafkaEventPublisher` |

## First-login activation (SCRUM-245)

`ActivateStaffAtFirstLoginService` (port `FirstLoginActivation`, wired only when `sumak.identity.gad.url` is set) runs inside `AuthenticateCallerService` when a validly signed access token carries a subject with no account:

1. The token's `preferred_username` (the national identifier; Keycloak username) must be 10 digits. It is turned into the same keyed `gad:` reference used by the import and is never stored or logged (port `StaffLoginClaims`, implemented by `OidcIdentityProvider`).
2. If that reference belongs to a `PRE_REGISTERED` account, the OIDC issuer/subject is bound, the status becomes `ACTIVE` (version +1, optimistic lock) and a `STAFF_FIRST_LOGIN_ACTIVATED` security event is appended. No roles are granted; an administrator assigns them afterwards.
3. Anything else (unknown reference, non-pre-registered account, already bound subject, concurrent activation) keeps the existing `ACCOUNT_NOT_AUTHORIZED` rejection.

Forced password change: a token only exists after Keycloak finished its required actions, so a valid token proves the first login completed. Marking federated (LDAP) users with the `UPDATE_PASSWORD` required action and LDAP as the credential source of truth is identity-provider configuration, not service code; it is not changed by this ticket.

## QA mobile registration deployment notes (SCRUM-317)

For synthetic QA and local fixtures only, POST `/graphql` with `query` set to
`mutation RegisterCitizen($input: RegisterCitizenInput!) { registerCitizen(input: $input) }`
and `variables.input` per `contracts/graphql/citizen-registration-v1.graphqls`.
The BFF calls `CitizenRegistrationService.RegisterCitizen` from
`contracts/protobuf/identity/v1/citizen_registration.proto`. Separate contracts
preserve the frozen institutional Identity v1 surface and its regression checks.
A duplicate or reserved number returns `false`.
The per-instance limit is 20 attempts/minute. Passwords need 12–128 characters
including upper and lower case, digit and special character. Keycloak stores
the synthetic username, names, email and credential; birth date, phone and
confirmation stay on the client. No registry, eligibility or profile record is created.
This is the [RF-AUTH synthetic exception](https://sumak-project.atlassian.net/wiki/spaces/SUMAK/pages/10354692).

Set `SUMAK_ENV=qa` or use local `dev` with `SUMAK_LOCAL_REGISTRATION=true`.
Identity needs the existing `SUMAK_IDENTITY_GAD_REFERENCE_KEY` and the Keycloak
admin client with `manage-users` and `view-realm`. Assign `kc-admin-api` as
a default client scope on `identity-svc-admin` for Keycloak 26.8, including
persisted realms where startup skips import. The QA deploy helper requires
exactly one source Secret in `sumak-qa` with that key, excluding the runtime
copy `identity-svc-db`. It stops before deployment if the source is missing or
ambiguous. Reconcile persisted realms:
grant `CITIZEN` before enabling a new account; check disabled accounts after
provider failures. Only directory users mapped to `STAFF_DIRECTORY` without
`CITIZEN` may activate staff links. The demo login is `9999999901` with the
existing `DEMO_USER_PASSWORD`. Use a separate non-staff number for signup.

## Resilience (SCRUM-355, ADR-0003, ADR-0024)

Keycloak admin calls go through `ResilientKeycloakProvider` (decorator over the existing ports). `terminateSessions` is idempotent: timeout, bounded retry with backoff and circuit breaker. `create` is not idempotent: timeout and breaker only, never retried. Properties under `sumak.identity.oidc.admin.resilience.*` (defaults: 2 attempts, breaker opens after 5 failures for 30 s). Not wrapped on purpose: the JWKS fetch (Nimbus already applies timeout, cache and fail-closed).
