# vote-tally-svc

Vote tally (escrutinio), slice 1 ([SCRUM-398](https://sumak-project.atlassian.net/browse/SCRUM-398)). Database `sumak_vote_tally`.
Synthetic data only. Not deployed and not wired into compose or Helm yet. Status: propuesto / pendiente; nothing here is evidence of real-vote readiness.

## What exists

- Domain (framework-free, no logs): `Scoring` (rank 1/2/3 = 3/2/1 points), `SealedBallot` (up to 3 choices, each option once and each rank once),
  `OptionScore` (votes <= points <= 3 * votes), `TallyRun` (`PENDING -> RUNNING -> VERIFIED -> PUBLISHED`, `RUNNING -> FAILED`; any other
  transition throws `InvalidTransitionException`).
- Flyway `V1__create_vote_tally_schema.sql`: `vote_tally_run` (UNIQUE `process_ref, seal_version, algorithm_version`), `vote_results_view`
  (CHECK `votes <= weighted_points <= 3 * votes`), `outbox_event`, `idempotency_record` (PK `scope_key, operation, command_id`).
  No voter, token or ballot data. `inbox_event` and `vote_close_report` come with later slices.
- gRPC `sumak.votetally.v1.VoteTally/RegisterTallyRun` (`contracts/protobuf/votetally/v1/vote_tally_service.proto`), service credential
  `VOTE_TALLY_GRPC_SERVICE_TOKEN` (empty refuses every call). Idempotent by `command_id`; replay returns the same run; other content is
  `FAILED_PRECONDITION` (`IDEMPOTENCY_CONFLICT`); malformed input is `INVALID_ARGUMENT`; store failure is `UNAVAILABLE`.
- Configuration (injected only): `VOTE_TALLY_DB_URL`, `VOTE_TALLY_DB_USERNAME`, `VOTE_TALLY_DB_PASSWORD`, `VOTE_TALLY_GRPC_*`; migrations use the
  `migration` profile with `VOTE_TALLY_DB_MIGRATION_USERNAME` / `VOTE_TALLY_DB_MIGRATION_PASSWORD`. Logs are JSON, OpenTelemetry goes by OTLP to the Collector only.

## Decisions and gaps

- Ballot rule: up to 3 distinct options with distinct ranks (RF-VOTE-06); rank 2 without rank 1 is valid, instead of the data dictionary's "contiguous ranks".
- Contract addition: the contract defines no operation that creates a tally run; `RegisterTallyRun` is proposed and needs contract review.
- The rule "tally only after the process is closed" is NOT enforced: it needs vote-ballot-svc `GetSealedManifest` (slice 2). Until then any caller with the credential can register a run.
- `started_at` is NOT NULL in the data dictionary, so it holds the registration instant until the run starts.
- No events are emitted (the outbox table exists, no relay or inbox yet). No external calls; `libs/sumak-resilience` joins with the first outbound call.

## Validation

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64 ./gradlew --no-daemon :services:vote-tally-svc:check
```

`PostgresTallyRunRepositoryIT` needs Docker (Testcontainers); without it that gate is `NOT_RUN`.
