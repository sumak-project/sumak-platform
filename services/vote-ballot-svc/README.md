# vote-ballot-svc (urna)

Slice 1 of the ballot box ([SCRUM-399](https://sumak-project.atlassian.net/browse/SCRUM-399)): `InstallBallotSnapshot`
over internal gRPC (`contracts/protobuf/ballot/v1/ballot_service.proto`). Not deployed; not wired into compose or Helm yet.

## Behavior

- Installs the immutable snapshot of a voting process (state `READY`): options (unique `option_ref`, optional territory),
  `opens_at` < `closes_at`, rule and protocol versions, public key, signature and `snapshot_hash`.
- Idempotent twice: by `command_id` (same id and content replays the answer; other content is `IDEMPOTENCY_CONFLICT`) and
  by process (same `snapshot_hash` is accepted again; another hash is `SNAPSHOT_CONFLICT`). Snapshot, options and
  idempotency record commit in one transaction. No event is emitted (the contract defines none for install).
- Every call needs the service credential (`BALLOT_GRPC_SERVICE_TOKEN`); empty means every call is refused.

## Known gaps (stated, not hidden)

- The signature and the canonical hash are stored as received and are NOT verified: the signature protocol needs a
  cryptography review (no homemade crypto). Treat the stored values as unverified.
- `command_id` is not in the documented contract; it is added in the `.proto` for ADR-0010 (contract gap to reconcile).
- Outbox and inbox tables exist but nothing writes or relays them yet.

## Urna observability (ADR-0008)

No OpenTelemetry: no SDK, exporter, instrumentation, `traceparent` or `trace_id`/`span_id`; only `correlation_id`.
The module uses only `libs/sumak-logging` (with `urna=true`) and excludes every OpenTelemetry artifact, because
`sumak-observability`, `sumak-service-support` and `sumak-messaging` pull OpenTelemetry in (so gRPC lifecycle, credential
check and transactions are small local classes). The service refuses to start if any `OTEL_*` variable is injected.
`UrnaNoObservabilityTest` fails the build on any OpenTelemetry class, dependency, logging appender or trace identifier.

## Configuration (environment only)

`BALLOT_DB_URL`, `BALLOT_DB_USERNAME`, `BALLOT_DB_PASSWORD`, `BALLOT_GRPC_PORT` (9090), `BALLOT_GRPC_SERVICE_TOKEN`,
`BALLOT_GRPC_SHUTDOWN_GRACE`. Migrations run once with the `migration` profile
(`BALLOT_DB_MIGRATION_USERNAME`, `BALLOT_DB_MIGRATION_PASSWORD`, role `ballot_owner`).

## Tests

`./gradlew :services:vote-ballot-svc:check`: unit, ArchUnit (hexagonal, no-OpenTelemetry, log guards), gRPC contract and
Testcontainers PostgreSQL integration tests (`*IT`, need Docker).
