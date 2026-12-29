# registry-svc

Voter-roll registry: scaffold ([SCRUM-378](https://sumak-project.atlassian.net/browse/SCRUM-378)) and the fail-closed eligibility check ([SCRUM-380](https://sumak-project.atlassian.net/browse/SCRUM-380)). Decision record: `architecture/decisions/ADR-0025-registry-integration-and-key-custody.md`.
Data model: `docs/10_Datos/registry-svc.md` (database `sumak_registry`). Synthetic data only. Not deployed to AWS.

## What exists

- Domain: `RegistryImportBatch` (immutable; `RECEIVED -> VALIDATED -> ACTIVE | REJECTED`; any other transition throws
  `InvalidTransitionException`; counts must be `>= 0` and `accepted + rejected <= rows`) and `RegistryRecord`
  (inclusive validity window `valid_from` / optional `valid_until`; `valid_until < valid_from` is rejected; its
  `toString` exposes no personal data and ciphertext is defensively copied).
- Flyway `V1__create_registry_schema.sql`: `registry_import_batch`, `registry_record`, `outbox_event`, `inbox_event`,
  `idempotency_record`, with `UQ(source_system, external_key)`, `UQ(batch_id, document_hmac)` and count/date CHECKs.
- Ports: `BatchRepository`, `EventOutbox`, `MediaReferenceValidator` (no adapter yet); `RegistryRecordRepository`,
  `IdempotencyStore`, `ValidationRepository`, `UnitOfWork` (JDBC adapters); `HmacKeyProvider` (refuse-all adapter).
- ArchUnit: hexagonal, SOLID, CQRS separation (ADR-0014), logging and observability guards.
- OpenTelemetry bootstrap through `libs/sumak-observability` (OTLP to the Collector only) and JSON logging
  (`logback.xml`, `libs/sumak-logging`).

## Import batch lease and V3 schema (SCRUM-383, first slice)

- Domain: `RegistryImportBatch.claim(workerId, now, leaseDuration)` works only from `RECEIVED` and only when no lease is
  active (none, or expired at `now`); it counts an attempt. `release(workerId, now)` gives the lease back (holder only).
  `validated(...)` ends the lease; `rejected(reasonCode, now)` (VALIDATED -> REJECTED) needs a short upper-case code.
  Lease conflicts throw `LeaseHeldException`; wrong states throw `InvalidTransitionException`. No new states.
- Flyway `V3__add_batch_lease_and_record_key_id.sql` (forward-only, V1/V2 untouched): `registry_import_batch` gets
  `claimed_by`, `lease_until`, `attempts` (default 0), `reject_reason`, with pair/status/non-negative CHECKs and
  an index `(status, lease_until)`; `registry_record` gets NULLABLE `key_id` and `cipher_version` (set together).
  They stay nullable until the envelope cipher fills them; tightening is a later migration.
- Not in this slice: the RabbitMQ worker, the cipher/KMS and Terraform. The domain carries no logs by rule; the worker use case will log.
- Validation: unit tests `RegistryImportBatchLeaseTest`, `RegistryBatchLeaseSchemaTest`; PostgreSQL checks in
  `RegistrySchemaIT` (needs Docker, `NOT_RUN` where Docker is unavailable).

## CheckEligibility (SCRUM-380)

- Contract: `contracts/protobuf/registry/v1/registry_service.proto`, `sumak.registry.v1.RegistryEligibility/CheckEligibility`
  (additive v1; routed to this service in `config/ci/path-routing.json`). Callers: identity-svc, vote-eligibility-svc,
  incident-svc (caller -> registry only). Each call carries the service credential (`REGISTRY_GRPC_SERVICE_TOKEN`; empty
  refuses every call).
- Response is minimal: `decision` (ALLOW/DENY/PENDING), `validation_ref`, `expires_at` (ALLOW only). No name, birth date or
  document; unknown and ineligible documents are indistinguishable (both DENY).
- Fail closed (`CheckEligibilityService`): ALLOW needs an ACTIVE record in the latest ACTIVE batch, valid today (UTC), and a
  non-blank `proof_ref` (titularidad) and a valid `rule_ref`. No record, inactive/expired record or no proof is DENY (stored).
  The proof is checked first; a nil (all-zero) `rule_ref` is DENY with a WARN log (`RULE_REF_INVALID`) and nothing is stored
  (`registry_validation.rule_ref` is NOT NULL). A non-UUID `rule_ref` stays `INVALID_ARGUMENT` at the gRPC adapter. Unavailable roll, key custody
  or store is PENDING with an empty `validation_ref` (nothing stored; the caller re-checks with a new `request_key`). A
  failure to persist never returns ALLOW.
- Idempotent by `request_key`: stored in `idempotency_record` (digest of purpose, rule, proof and the document HMAC) and
  `registry_validation.request_key UNIQUE`. Same key and content replays the stored answer without re-evaluating; other
  content is `FAILED_PRECONDITION` (`IDEMPOTENCY_CONFLICT`). Concurrent same-key calls produce one row.
- The document is normalized (no spaces/hyphens, upper case, 5-20 letters or digits), then only its HMAC through the
  `HmacKeyProvider` port is used. It is never logged, traced or stored. Custody adapter: see "Key custody (SCRUM-381)"; without
  `REGISTRY_PEPPER_SECRET_ID` the refuse-all `UnavailableHmacKeyProvider` stays and every check answers PENDING.
- Flyway `V2__create_registry_validation.sql`: append-only `registry_validation` (trigger blocks UPDATE/DELETE), UNIQUE
  `request_key`, CHECKs on purpose, decision, ALLOW needs record and expiry, expiry after check.
- Adapters: `adapter.in` gRPC (`RegistryEligibilityGrpcService`, credential interceptor, error mapper with fixed
  `ErrorInfo` reasons); `adapter.out` JDBC (`PostgresRegistryRecords`, `PostgresValidations`, `PostgresIdempotencyStore`,
  `TransactionalUnitOfWork`). Clock port is `java.time.Clock`. Config: `REGISTRY_GRPC_*`, `REGISTRY_ELIGIBILITY_VALIDITY`
  (default `PT5M`).

## Configuration (injected environment)

`REGISTRY_DB_URL`, `REGISTRY_DB_USERNAME`, `REGISTRY_DB_PASSWORD` (runtime role, no DDL). Migrations run with the
`migration` profile and `REGISTRY_DB_MIGRATION_USERNAME` / `REGISTRY_DB_MIGRATION_PASSWORD` (`SET ROLE registry_owner`).

## Key custody (SCRUM-381, ADR-0025)

- Scope: HMAC pepper only. The cipher (envelope encryption of `document_cipher`/`name_cipher`) moved to SCRUM-383 (import
  worker), where it is first used.
- `SecretsManagerHmacKeyProvider` (`adapter.out`) reads one Secrets Manager secret, a JSON document
  `{"key_id": "...", "pepper": "..."}`, and computes `HMAC-SHA256(pepper, normalized document)` as lowercase hex. The AWS SDK
  lives only in `adapter.out` (ArchUnit `AWS_SDK_ONLY_IN_OUTBOUND_ADAPTERS`).
- Fail closed: read failure, timeout, open circuit, blank/malformed secret or missing `pepper`/`key_id` throws
  `HmacKeyUnavailableException` (answer PENDING). An expired pepper is never served stale. The pepper is cached for a bounded TTL
  (rotation takes effect within `REGISTRY_PEPPER_CACHE_TTL`).
- Read goes through `libs/sumak-resilience` (`registry-pepper-read`: idempotent, 2 attempts, circuit breaker, timeout; 4xx is
  not retried). Logs carry only the non-secret `key_id`, never the pepper, secret body, document or name.
- Environment (injected only): `REGISTRY_PEPPER_SECRET_ID` (empty = refuse-all default), `REGISTRY_PEPPER_REGION`
  (or `AWS_REGION`; required when the secret id is set), `REGISTRY_PEPPER_ENDPOINT` (local compatible store only),
  `REGISTRY_PEPPER_TIMEOUT` (`PT2S`), `REGISTRY_PEPPER_CACHE_TTL` (`PT5M`), `REGISTRY_PEPPER_FAILURE_THRESHOLD` (5),
  `REGISTRY_PEPPER_OPEN_DURATION` (`PT30S`). Credentials come from the SDK default chain (pod role), never from code.
- Gaps: the secret, its KMS key and the runtime role permission (`secretsmanager:GetSecretValue` on that secret only) are NOT
  provisioned (Terraform needs explicit user approval); no integration test against Secrets Manager/LocalStack (`NOT_RUN`);
  the `HmacKeyProvider` port returns only the HMAC, so the `key_id` is not yet stored with the row (needed with rotation and
  the import worker, SCRUM-383).

## Scoped exceptions and defaults to confirm

- Excluded: GraphQL surface, RabbitMQ import worker, events and outbox relay, envelope cipher (SCRUM-383),
  batch/media adapters. The domain and ports carry no logs (domain is framework-free by rule); logs live in the use case
  and the adapters.
- Gaps: `proof_ref` presence is required but its content is not verified (needs the evidence contract); age/minor checks are not applied;
  `rule_ref` is only checked for being non-nil: whether config-svc knows the rule (`GetEffectiveRule`) and the rule parameters are not verified (follow-up ticket); `CheckEligibility` takes the document
  directly because the `registryRef/challenge` flow of the contract is undefined; the gRPC listener is plaintext and the
  service credential is a shared token (mTLS or identity authority is a follow-up, as in geo-svc).
- `RegistryRecord.status` values `ACTIVE`/`INACTIVE` are an assumption (the data dictionary gives only the default).
- `REJECTED` is reachable only from `VALIDATED`, as documented. A file that fails before validation has no rejection
  path yet; decide with the import worker slice.
- `SHA-256`/HMAC columns are `VARCHAR(64)` with a length CHECK (SonarCloud `plsql:CharVarchar`), same as media-svc.
- `registry_import_batch` stays PII-restricted: `object_ref` is a media-svc reference, never a URL.

## Validation

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64 ./gradlew --no-daemon :services:registry-svc:check
```

`RegistrySchemaIT` needs Docker (Testcontainers); without it that gate is `NOT_RUN`.

## Import ingress `RegistryImport.RequestRegistryImport` (SCRUM-387)

- Contract: additive service `sumak.registry.v1.RegistryImport` in `registry_service.proto` (request: `command_id`, `media_ref`
  (UUID of the file in media-svc), `digest` (lowercase hex SHA-256); response: `batch_id`, `status` = `BatchStatus` name,
  `RECEIVED` for a new batch). Existing messages and tags are untouched.
- Behaviour (`RequestRegistryImportService`): creates a `RECEIVED` batch through `BatchRepository` inside one `UnitOfWork`,
  idempotent by `command_id` (scope `registry-import`, digest of media_ref + digest). Same key and content returns the same
  `batch_id` (current status); other content is `FAILED_PRECONDITION` (`IDEMPOTENCY_CONFLICT`); malformed input is
  `INVALID_ARGUMENT`; store failure is `UNAVAILABLE`. Nothing is enqueued and the file is not read (worker: SCRUM-388/389).
- Caller restriction: its own credential, `REGISTRY_IMPORT_SERVICE_TOKEN` (`sumak.registry.grpc.import-token`), checked in
  constant time by `RegistryImportCredentialInterceptor` on this service only. Unset or blank: every import call is refused
  (fail closed). The eligibility token (`REGISTRY_GRPC_SERVICE_TOKEN`) cannot call import and vice versa. bff-admin is the only
  holder by deployment convention; the service cannot tell callers apart beyond the token (mTLS or a caller claim is deferred).
- Persistence: `PostgresBatchRepository` implements the full `BatchRepository` (all columns including lease, `reject_reason`,
  `row_version`; `update` is conditional on `row_version - 1`).
- Gaps: `source_system`, `external_key` and `effective_date` of docs/11 are not in the request. The ingress stores
  `source_system = registry-import-ingress`, `external_key = command_id` and `effective_date` = reception day (UTC); adding them is
  additive later. `media_ref` is not verified against media-svc and `digest` is not checked against the file (the worker does).
  Replay returns the batch's current status, not the first one. `docs/` and Confluence were not changed (no documented decision changed).
- Validation: unit `RequestRegistryImportServiceTest`, `RegistryImportCredentialInterceptorTest`, `RegistryImportGrpcServiceTest`;
  `PostgresBatchRepositoryIT` needs Docker (`NOT_RUN` locally).
