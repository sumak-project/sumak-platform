# budget-svc

Budget write-model slice 1 ([SCRUM-362](https://sumak-project.atlassian.net/browse/SCRUM-362)): fiscal years, budget
versions, programs, funding sources, budget lines, publication and closing, over internal gRPC
(`contracts/protobuf/budget/v1/budget_service.proto`). Publishing emits `BudgetPublished`
(`contracts/events/budget-v1.asyncapi.yaml`) through a transactional outbox. Not deployed yet; QA wiring (image,
database bootstrap, Helm values, ECR, secrets) is a later ticket.

Requirements covered: RF-BUDG-01 (annual budget per fiscal year), 02 (funding sources), 08 (lines), 09 (invariant),
15 (closed year is immutable), 16 (publish a version). ADR-0014: one service with `command` and `query` modules; the
query module (`ec.gob.sumak.budget.query`) is separated by ArchUnit (`CqrsSeparationTest`). In this slice the
published-budget read (`PublishedBudgets`) is served from the write database; the DynamoDB read store is slice S2.

## Behavior

- Every call carries the caller's access token; `identity-svc` (`MyAdminIdentity`) validates it. Without
  `BUDGET_IDENTITY_GRPC_TARGET` every call is refused.
- Writes need `WORKS_AND_FINANCE_ADMINISTRATOR` scoped `GLOBAL` (the budget is municipal); reads (`PublishedBudgets`)
  need any institutional role.
- Money is `numeric(18,2)` USD, exchanged as decimal strings. A line enforces `paid <= accrued <= committed <=
  codified` in the domain (`INVALID_ARGUMENT`, reason `BUDGET_INVARIANT_VIOLATED`) and again in a database CHECK.
- A closed fiscal year refuses every write (`FAILED_PRECONDITION`, `FISCAL_YEAR_CLOSED`); a replay of an earlier
  successful command still returns its first answer. No reopening in this slice.
- Only a `DRAFT` version accepts lines and can be published. `command_id` makes every command idempotent per account
  and operation (same id with another request: `IDEMPOTENCY_CONFLICT`). `expected_version` of publish and close is
  checked under a row lock (`ABORTED` when stale). Locks are taken version first, then fiscal year.
- A line's program and funding source must belong to the version's fiscal year, and its classifier item must exist.
- `BudgetPublished` carries `budgetVersionRef`, `year`, `publicationVersion` (the version number) and `asOf`; it is
  written in the same transaction as the publication.

## Scoped exceptions of this slice

- DynamoDB projection and GraphQL reads (RF-BUDG-14): slice S2. Funds saga with `works-svc` (reserve, release,
  `PaymentVoucherRegistered`, RF-BUDG-11/13): S3. Reforms (RF-BUDG-10), protected bags (05/06/07) and incident
  repairs (12): S4. Regulatory annexes and reports (RF-BUDG-17..22): out of this sprint.
- No RF-BUDG-04 check (sum of sources equals sum of destinations) yet, no accounting chart, no reopening of a closed
  year (the audited reopening of RF-BUDG-15), no withdrawal of a publication, no inbox consumer (the `inbox_event`
  table exists, empty).
- `BudgetPublished` has no `manifestRef` (documented in `docs/11_Contratos/01`): the manifest belongs to the S2
  projection. Fiscal years are limited to 2000..2100 (chosen bound; the data dictionary only says "CHECK year").
- Classifier: only `classification_release` and `budget_classifier_item`, with no import; the synthetic seed is
  opt-in (below).

## Operation

Database `sumak_budget_write` with `budget_owner`, `budget_migration` and `budget_runtime` roles (the runtime role
has DML only); migrate with the `migration` profile (`BUDGET_DB_MIGRATION_USERNAME`,
`BUDGET_DB_MIGRATION_PASSWORD`, `BUDGET_FLYWAY_LOCATIONS`). Runtime variables: `BUDGET_DB_URL`, `BUDGET_DB_USERNAME`,
`BUDGET_DB_PASSWORD`, `BUDGET_GRPC_ENABLED`, `BUDGET_GRPC_PORT`, `BUDGET_GRPC_SHUTDOWN_GRACE`,
`BUDGET_IDENTITY_GRPC_TARGET`, `BUDGET_IDENTITY_GRPC_ALLOW_PLAINTEXT`, `BUDGET_IDENTITY_GRPC_TIMEOUT`,
`BUDGET_OUTBOX_RELAY_ENABLED` (default `false`) and `BUDGET_KAFKA_BOOTSTRAP_SERVERS`. Telemetry is OTLP to the
Collector only (`OTEL_EXPORTER_OTLP_ENDPOINT`); logs are JSON with SLF4J and carry no tokens, amounts of a request
or personal data. Nothing is applied in any environment.

## Synthetic seed data

A synthetic classifier release (`SYN-CLASSIFIER-2026`) and three items for local and demo use are not applied by
default. To load them, run the migration with
`BUDGET_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed`. Never set it in PROD. Without items no line can
be created.

## Tests

`./gradlew :services:budget-svc:check` runs unit, ArchUnit (hexagonal, CQRS, SOLID, logging, observability) and
gRPC contract tests, then `integrationTest` (PostgreSQL Testcontainers: write flow, DB CHECK, concurrent
publication, outbox lease, runtime role without DDL, application boot; needs Docker).
