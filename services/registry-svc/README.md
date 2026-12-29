# registry-svc

Scaffold of the voter-roll registry ([SCRUM-378](https://sumak-project.atlassian.net/browse/SCRUM-378)).
Data model: `docs/10_Datos/registry-svc.md` (database `sumak_registry`). Synthetic data only. Not deployed to AWS.

## What exists

- Domain: `RegistryImportBatch` (immutable; `RECEIVED -> VALIDATED -> ACTIVE | REJECTED`; any other transition throws
  `InvalidTransitionException`; counts must be `>= 0` and `accepted + rejected <= rows`) and `RegistryRecord`
  (inclusive validity window `valid_from` / optional `valid_until`; `valid_until < valid_from` is rejected; its
  `toString` exposes no personal data and ciphertext is defensively copied).
- Flyway `V1__create_registry_schema.sql`: `registry_import_batch`, `registry_record`, `outbox_event`, `inbox_event`,
  `idempotency_record`, with `UQ(source_system, external_key)`, `UQ(batch_id, document_hmac)` and count/date CHECKs.
- Ports (interfaces only, no adapters): `BatchRepository`, `RegistryRecordRepository`, `EventOutbox`, `IdempotencyStore`,
  `MediaReferenceValidator`, `HmacKeyProvider`.
- ArchUnit: hexagonal, SOLID, CQRS separation (ADR-0014), logging and observability guards.
- OpenTelemetry bootstrap through `libs/sumak-observability` (OTLP to the Collector only) and JSON logging
  (`logback.xml`, `libs/sumak-logging`).

## Configuration (injected environment)

`REGISTRY_DB_URL`, `REGISTRY_DB_USERNAME`, `REGISTRY_DB_PASSWORD` (runtime role, no DDL). Migrations run with the
`migration` profile and `REGISTRY_DB_MIGRATION_USERNAME` / `REGISTRY_DB_MIGRATION_PASSWORD` (`SET ROLE registry_owner`).

## Scoped exceptions and defaults to confirm

- Excluded: gRPC/GraphQL adapters, RabbitMQ import worker, `registry_validation`, `CheckEligibility`, events and relay.
  The ports have no implementation, so the service has no runtime behavior yet. The domain and ports carry no logs
  (domain is framework-free by rule); log statements arrive with the first application services and adapters.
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
