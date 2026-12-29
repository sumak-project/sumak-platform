# vote-eligibility-svc

Vote processes and, in later slices, voter eligibility and anonymous credential issuance. Slice 1
([SCRUM-397](https://sumak-project.atlassian.net/browse/SCRUM-397)) creates a vote process in DRAFT with its
options. Data model: `docs/10_Datos/vote-eligibility-svc.md` (database `sumak_vote_eligibility`). Synthetic data
only. Not deployed to AWS and not in `infra/local` compose or Helm yet (slice 2 follow-up).

## What exists (slice 1)

- Domain (framework-free): `VoteProcess` aggregate (id, title, opens_at, closes_at, status `DRAFT|OPEN|CLOSED`, rule_ref,
  protocol_version, optional territory_version_ref, row_version) and `VoteOption` (program_ref unique per process,
  optional parish_ref, display_label, enabled). Invariants: `closes_at > opens_at`, at least one enabled option, unique
  `program_ref`, bounded text. Only DRAFT creation is enforced; OPEN/CLOSED transitions arrive later.
- Flyway `V1__create_vote_eligibility_schema.sql`: `vote_process`, `vote_option`, `outbox_event`, `inbox_event`,
  `idempotency_record`. The invariants are also CHECK/UNIQUE constraints. Migrations run with the `migration` profile as
  `vote_eligibility_owner`; the runtime role has no DDL.
- gRPC `sumak.voteeligibility.v1.VoteProcessAdmin/CreateVoteProcess`
  (`contracts/protobuf/voteeligibility/v1/vote_eligibility_service.proto`, routed in `config/ci/path-routing.json`).
  Idempotent by `command_id`: same id and content returns the same process; other content is `FAILED_PRECONDITION`
  (`IDEMPOTENCY_CONFLICT`); structurally invalid input is `INVALID_ARGUMENT`; store failure is `UNAVAILABLE`. Caller:
  bff-admin with the service credential; an empty `VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN` refuses every call.
- Outbox: the table and the `EventOutbox` port exist, but NO event is emitted in this slice (the first fact,
  `VoteProcessPrepared`, needs the ballot snapshot of slice 3). The inbox table exists for later consumers.
- Anonymity: no voter identity, GPS, JWT subject or ballot data is modelled, stored or logged; there is no link or
  trace correlation toward vote-ballot-svc. Guarded by `AnonymityGuardTest`, `LoggingArchitectureTest` and
  `VoteEligibilitySchemaTest`. Logs carry identifiers only (process id, command id), never titles or labels.
- ArchUnit: hexagonal, SOLID, CQRS separation (ADR-0014), logging, observability. OpenTelemetry over OTLP only
  (`libs/sumak-observability`); JSON logs (`libs/sumak-logging`).

## Known gaps (stated, not hidden)

- `rule_ref`, `program_ref`, `parish_ref` and `territory_version_ref` are stored UNVALIDATED in DRAFT. Validation against
  config-svc, budget-svc and geo-svc (fail closed before OPEN) is slice 2.
- Not in this slice: allocation fields, snapshot hash and public key reference of the data dictionary, OpenVoteProcess,
  CloseVoteProcess, queries, eligibility/participation/credential tables, events, Kafka topics, Helm/compose/Terraform and
  database bootstrap roles. The listener is plaintext with a shared token (as in registry-svc).
- `docs/` gaps found: no idempotency table in the dictionary (added here, as in registry-svc), process states not
  enumerated, closing event name conflict (`ParticipationWindowClosed` vs `VotingProcessClosed`). `docs/` was not changed.

## Configuration (injected environment)

`VOTE_ELIGIBILITY_DB_URL`, `VOTE_ELIGIBILITY_DB_USERNAME`, `VOTE_ELIGIBILITY_DB_PASSWORD` (runtime role).
`VOTE_ELIGIBILITY_DB_MIGRATION_USERNAME` / `VOTE_ELIGIBILITY_DB_MIGRATION_PASSWORD` for the `migration` profile.
`VOTE_ELIGIBILITY_GRPC_ENABLED`, `VOTE_ELIGIBILITY_GRPC_PORT` (9090), `VOTE_ELIGIBILITY_GRPC_SHUTDOWN_GRACE`,
`VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN`. OpenTelemetry: `OTEL_EXPORTER_OTLP_ENDPOINT`, `OTEL_TRACES_SAMPLER_ARG`,
`APP_VERSION`, `SUMAK_ENV`, `SUMAK_LOG_LEVEL`.

## Validation

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64 ./gradlew --no-daemon :services:vote-eligibility-svc:check
```

`PostgresVoteProcessRepositoryIT` needs Docker (Testcontainers); without it that gate is `NOT_RUN`.
