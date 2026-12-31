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
- Outbox: the table and the `EventOutbox` port exist; `VoteProcessPrepared` is emitted by OpenVoteProcess (SCRUM-408).
  The inbox table exists for later consumers.
- Anonymity: no voter identity, GPS, JWT subject or ballot data is modelled, stored or logged; the only link toward
  vote-ballot-svc is the process-level InstallBallotSnapshot client (no trace correlation, correlation id only). Guarded by `AnonymityGuardTest`, `LoggingArchitectureTest` and
  `VoteEligibilitySchemaTest`. Logs carry identifiers only (process id, command id), never titles or labels.
- ArchUnit: hexagonal, SOLID, CQRS separation (ADR-0014), logging, observability. OpenTelemetry over OTLP only
  (`libs/sumak-observability`); JSON logs (`libs/sumak-logging`).

## OpenVoteProcess (SCRUM-408)

- gRPC `VoteProcessAdmin/OpenVoteProcess` (additive proto change; name taken from `docs/11_Contratos/02`, GraphQL
  `openVoteProcess` -> gRPC `OpenVoteProcess`). Input `command_id`, `process_id`, `expected_version`; output
  `process_id`, `status` (OPEN), `row_version`, `snapshot_hash`.
- Flow (`OpenVoteProcessService`): check DRAFT and version, build the snapshot, call the urna
  `InstallBallotSnapshot` (outside any DB transaction; idempotent by command id and process hash), then ONE local
  transaction registers the idempotency record, moves the process to OPEN with the hash (optimistic update on
  `row_version`) and writes the `VoteProcessPrepared` outbox row. A rejection or outage leaves the process in DRAFT with
  no record, so the same command can be retried; a retry after success is answered locally without calling the urna.
- Errors: `INVALID_ARGUMENT INVALID_REQUEST`, `NOT_FOUND PROCESS_NOT_FOUND`, `FAILED_PRECONDITION PROCESS_NOT_DRAFT |
  IDEMPOTENCY_CONFLICT | BALLOT_REJECTED` (`ballot_reason` in the `ErrorInfo` metadata), `ABORTED VERSION_CONFLICT`,
  `UNAVAILABLE BALLOT_UNAVAILABLE | STORE_UNAVAILABLE`.
- Outbound client (`adapter.out`): `GrpcBallotSnapshotInstaller` wrapped by `ResilientBallotSnapshotInstaller`
  (`libs/sumak-resilience`: IDEMPOTENT, timeout, bounded retry, circuit breaker; a rejection is not retried nor counted).
  Sends process-level data and the correlation id only (no trace context, no voter identifier).
- Flyway `V2__add_vote_process_snapshot_hash.sql`: `snapshot_hash CHAR(64)`; non-DRAFT rows must carry it.
- Scoped decisions: (1) the documented READY state is not modelled, DRAFT goes straight to OPEN once the urna accepts;
  (2) the eligibility snapshot is a STUB (`StubEligibilitySnapshotBuilder`: hash of the frozen process definition,
  UNSIGNED placeholder bytes) until the registry-svc CheckEligibility integration and signing protocol (ADR-0025);
  (3) `VoteProcessPrepared` stays PENDING in the outbox: no relay or Kafka topic is wired in this slice.
- Configuration: `VOTE_ELIGIBILITY_BALLOT_GRPC_TARGET`, `VOTE_ELIGIBILITY_BALLOT_SERVICE_TOKEN` (the ballot service
  credential), `VOTE_ELIGIBILITY_BALLOT_ALLOW_PLAINTEXT` (local only), and the optional `..._TIMEOUT`,
  `..._ATTEMPT_TIMEOUT`, `..._ATTEMPTS`, `..._RETRY_DELAY`, `..._FAILURE_THRESHOLD`, `..._OPEN_DURATION`. Without a
  target or token every opening is refused with `BALLOT_UNAVAILABLE` (fail closed).

## Known gaps (stated, not hidden)

- `rule_ref`, `program_ref`, `parish_ref` and `territory_version_ref` are stored UNVALIDATED in DRAFT. Validation against
  config-svc, budget-svc and geo-svc (fail closed before OPEN) is slice 2.
- Not in this slice: allocation fields and the public key reference of the data dictionary, CloseVoteProcess, queries, eligibility/participation/credential tables, events, Kafka topics, Helm/compose/Terraform and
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

## Vote content for the citizen app (SCRUM-438)

Everything the mobile vote flow shows is entered by administrators through bff-admin and stored here.

- Flyway `V3__add_vote_content_presentation.sql`: `vote_process` gets `title_ki`, `description_es`, `description_ki`;
  `vote_option` (a program card) gets `position`, `label_ki`, `description_es/ki`, `icon`, `tint`
  (`BLUE|PINK|TEAL|GREEN|ORANGE|PURPLE`) and `audio_seconds`; new `vote_option_project` (`name_es`, `name_ki`,
  `duration_value` + `duration_unit` `MONTHS|WEEKS`, `cost_usd`). Texts are Spanish with an optional Kichwa version.
- gRPC (additive, `VoteProcessAdmin`): `ListVoteProcesses`, `GetVoteProcess`, `UpdateVoteProcess`, `AddVoteOption`,
  `UpdateVoteOption` (replaces the option content and its complete project list), `CloseVoteProcess`; `CreateVoteProcess`
  accepts the same content. Every command is idempotent by `command_id`, guarded by `expected_version`, and commits its
  outbox event (`VoteProcessContentChanged`, `VoteProcessClosed`) in the same transaction. Content changes are DRAFT only
  because the ballot snapshot is frozen when the process opens; `CloseVoteProcess` needs OPEN (`PROCESS_NOT_OPEN`).
  Ballot casting and the anonymity services are untouched.
- Synthetic seed (never PROD): `src/main/resources/db/seed/R__seed_synthetic_vote_content.sql` is a repeatable, idempotent
  migration with the participatory budget 2027 (6 programs, 15 projects) and two closed historical processes, taken from
  the mobile mock. It is in a separate Flyway location: add `classpath:db/seed` to `VOTE_ELIGIBILITY_FLYWAY_LOCATIONS`
  (`infra/local/.env.example` does it for the local stack). Without the location nothing is written. The seeded OPEN
  process carries a synthetic snapshot hash and no snapshot is installed in the urna, so it is readable but not votable
  until the casting slices land.
- Read side: `VoteProcessQueryService` over the `VoteProcessCatalog` port. Known gap: it lives in the application
  package, not in the `query` module, because `CqrsSeparationTest` forbids the query module from using JDBC; a real
  projection is a later slice.

