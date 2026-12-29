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
  `HmacKeyProvider` port is used. It is never logged, traced or stored. The production custody adapter (pepper in Secrets
  Manager/KMS) is NOT built: `UnavailableHmacKeyProvider` refuses, so a deployed service answers PENDING until that ticket.
- Flyway `V2__create_registry_validation.sql`: append-only `registry_validation` (trigger blocks UPDATE/DELETE), UNIQUE
  `request_key`, CHECKs on purpose, decision, ALLOW needs record and expiry, expiry after check.
- Adapters: `adapter.in` gRPC (`RegistryEligibilityGrpcService`, credential interceptor, error mapper with fixed
  `ErrorInfo` reasons); `adapter.out` JDBC (`PostgresRegistryRecords`, `PostgresValidations`, `PostgresIdempotencyStore`,
  `TransactionalUnitOfWork`). Clock port is `java.time.Clock`. Config: `REGISTRY_GRPC_*`, `REGISTRY_ELIGIBILITY_VALIDITY`
  (default `PT5M`).

## Configuration (injected environment)

`REGISTRY_DB_URL`, `REGISTRY_DB_USERNAME`, `REGISTRY_DB_PASSWORD` (runtime role, no DDL). Migrations run with the
`migration` profile and `REGISTRY_DB_MIGRATION_USERNAME` / `REGISTRY_DB_MIGRATION_PASSWORD` (`SET ROLE registry_owner`).

## Scoped exceptions and defaults to confirm

- Excluded: GraphQL surface, `RequestRegistryImport`, RabbitMQ import worker, events and outbox relay, KMS custody adapter,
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
