# vote-ballot-svc (urna)

Slices 1-2 of the ballot box ([SCRUM-399](https://sumak-project.atlassian.net/browse/SCRUM-399),
[SCRUM-409](https://sumak-project.atlassian.net/browse/SCRUM-409)): `InstallBallotSnapshot` and `SealBallotSet`
over internal gRPC (`contracts/protobuf/ballot/v1/ballot_service.proto`). Not deployed; not wired into compose or Helm yet.

## Behavior

- Installs the immutable snapshot of a voting process (state `READY`): options (unique `option_ref`, optional territory),
  `opens_at` < `closes_at`, rule and protocol versions, public key, signature and `snapshot_hash`.
- Idempotent twice: by `command_id` (same id and content replays the answer; other content is `IDEMPOTENCY_CONFLICT`) and
  by process (same `snapshot_hash` is accepted again; another hash is `SNAPSHOT_CONFLICT`). Snapshot, options and
  idempotency record commit in one transaction. No event is emitted (the contract defines none for install).
- Every call needs the service credential (`BALLOT_GRPC_SERVICE_TOKEN`); empty means every call is refused.

### SealBallotSet (SCRUM-409)

- Closes the ballot set of a process at or after `closes_at` (server clock, never the caller's) and answers
  `seal_version` (always 1: one final seal per process), `manifest_hash`, `count` and `state=SEALED`.
- Before the deadline: `FAILED_PRECONDITION BALLOT_SET_NOT_CLOSED`. Unknown process: `NOT_FOUND PROCESS_NOT_FOUND`.
  A `snapshot_hash` other than the installed one: `FAILED_PRECONDITION SNAPSHOT_CONFLICT`.
- Idempotent by `command_id` and by process: a retry, or a new command for an already sealed process, returns the
  stored seal and writes nothing. Reusing a `command_id` with other content is `IDEMPOTENCY_CONFLICT`.
- Local lock: the process row is read `FOR UPDATE`; in the same transaction the seal row, the `SEALED` state, the
  `BallotSetSealed` outbox event (process level: process, seal version, manifest hash, count) and the idempotency
  entry commit together. V2 triggers make `SEALED` final (no state change, no new `anonymous_ballot`), so a reopen
  is impossible even through SQL. Installing the same snapshot again keeps the process `SEALED`.
- Manifest: SHA-256 over a versioned header and the ballot commitments ordered by their random id, length prefixed.
  No per-ballot value leaves the service.

## Known gaps (stated, not hidden)

- The seal `signature` is stored empty (column is NOT NULL per the data dictionary): signing the manifest needs the
  same cryptography review as the snapshot signature. The outbox row stays `PENDING` (no relay or broker yet).
- `anonymous_ballot` exists only as structure (the seal needs a set to count); nothing writes ballots until the
  acceptance slice, so every seal today has `count = 0`.

- The signature and the canonical hash are stored as received and are NOT verified: the signature protocol needs a
  cryptography review (no homemade crypto). Treat the stored values as unverified.
- `command_id` is not in the documented contract; it is added in the `.proto` for ADR-0010 (contract gap to reconcile).
- The inbox table exists but nothing writes it; the outbox is written by the seal but never relayed.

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
