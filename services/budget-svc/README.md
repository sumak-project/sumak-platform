# budget-svc

Budget write-model slice 1 ([SCRUM-362](https://sumak-project.atlassian.net/browse/SCRUM-362)): fiscal years, budget
versions, programs, funding sources, budget lines, publication and closing, over internal gRPC
(`contracts/protobuf/budget/v1/budget_service.proto`). Publishing emits `BudgetPublished`
(`contracts/events/budget-v1.asyncapi.yaml`) through a transactional outbox. Not deployed yet; QA wiring (image,
database bootstrap, Helm values, ECR, secrets) is a later ticket.

Requirements covered: RF-BUDG-01 (annual budget per fiscal year), 02 (funding sources), 08 (lines), 09 (invariant),
15 (closed year is immutable), 16 (publish a version). ADR-0014: one service with `command` and `query` modules; the
query module (`ec.gob.sumak.budget.query`) is separated by ArchUnit (`CqrsSeparationTest`). In this slice the
published-budget read (`PublishedBudgets`) is still served from the write database by the command side; the DynamoDB read
model below is slice S2a ([SCRUM-363](https://sumak-project.atlassian.net/browse/SCRUM-363)).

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

## Read model (query module, SCRUM-363)

`ec.gob.sumak.budget.query` projects `BudgetPublished` into the dedicated DynamoDB table `sumak_budget_read`
(`docs/10_Datos/budget-svc.md`, part B). Hexagonal layout: `ProjectionStore` and `PublishedBudgetReader` ports,
`ProjectBudgetPublishedService` and `PublishedBudgetReadService` (by fiscal year, latest, or one version), a DynamoDB
adapter (`query.dynamodb`, the only code that touches the AWS SDK) and a Kafka consumer (`query.kafka`). ArchUnit keeps
the query module apart from the command side (`CqrsSeparationTest`) and the SDK inside its adapter
(`ReadModelArchitectureTest`).

- Items: `OVERVIEW` with PK `YEAR#<year>#PUBLIC_APPROVED` and SK `OVERVIEW#<publication version, 10 digits>`, plus an
  `INBOX` control item (`EVENT#budget-svc#<eventId>`). Inbox and item are written in one conditional
  `TransactWriteItems`: replaying an event id has no second effect, the same id with another digest is refused and
  dead-lettered, and an older `aggregateVersion` never overwrites a newer item (`STALE`, still recorded).
- Consumer: manual offset commit after the transaction; a store failure pauses the partition, a malformed or tampered
  event goes to the dead-letter topic (ids and digest only, never the payload). A span per record (OTLP only).
- Variables (all optional until enabled): `BUDGET_READ_ENABLED` (default `false`), `BUDGET_READ_DYNAMODB_TABLE`
  (`sumak_budget_read`), `BUDGET_READ_DYNAMODB_REGION` (falls back to `AWS_REGION`), `BUDGET_READ_DYNAMODB_ENDPOINT`
  (only for a local DynamoDB; empty in AWS), `BUDGET_READ_KAFKA_ENABLED` (default `false`),
  `BUDGET_READ_KAFKA_BOOTSTRAP_SERVERS`, `BUDGET_READ_KAFKA_TOPIC`, `BUDGET_READ_KAFKA_DEAD_LETTER_TOPIC`,
  `BUDGET_READ_KAFKA_GROUP_ID`. Credentials come from the SDK default chain (pod role), never from configuration. The
  table is created by infrastructure code, not by the service (Terraform for it is not part of this ticket).
- Not exposed yet: no gRPC or GraphQL adapter reads the query services (CQRS forbids the command-side adapter from
  using them); that wiring and RF-BUDG-14 are the next read-side slice.

## Funds reservation saga (SCRUM-364, choreography, ADR-0010)

`ReserveFundsService` (application) consumes `PaymentVoucherRegistered` and answers with `FundsReserved` or
`FundsRejected`. One local PostgreSQL transaction: inbox dedupe by `event_id` (shared `JdbcInbox`, table `inbox_event`,
reshaped by `V2`), one decision per `requestRef`, `SELECT ... FOR UPDATE` on the `budget_line` row, available =
`codified_amount - committed_amount`, the decision row in `funds_commitment` (unique `request_ref`), `committed_amount`
increased by the exact amount, and the outcome in the transactional outbox. Money is `NUMERIC(18,2)` / `BigDecimal`;
the amount must be positive with at most two decimals.

- In: `PaymentVoucherRegistered` (producer `works-svc`, key `certificateRef`; default topic
  `sumak.works.payment-voucher-registered.v1`): `eventId`, `certificateRef`, `workRef`, `lineRef`, `requestRef`,
  `claimedAmount` (JSON number or decimal string), `state`, `version`. The source of the funds is the voucher
  (`sourceKind = PAYMENT_VOUCHER`, `sourceRef = certificateRef`).
- Out (same envelope as `BudgetPublished`: `eventId`, `occurredAt`, `aggregateId` = `requestRef`, `aggregateVersion`;
  key `requestRef`):
  - `FundsReserved` (topic `sumak.budget.funds-reserved.v1`): `requestRef`, `sourceKind`, `sourceRef`, `commitmentRef`,
    `amount`, `state = RESERVED`, `version`.
  - `FundsRejected` (topic `sumak.budget.funds-rejected.v1`): `requestRef`, `sourceKind`, `sourceRef`, `reasonCode`
    (`INSUFFICIENT_FUNDS`, `LINE_NOT_FOUND`, `LINE_NOT_PUBLISHED`), `state = REJECTED`, `version`.
- Idempotency: the same event id has no second effect; another event for an already decided `requestRef` creates no
  commitment and emits nothing (a rejection stays final); an event id reused with other content is dead-lettered.
  Malformed events (including a non-positive or non-exact amount) are dead-lettered with ids and digest only.
- Consumer variables (off by default): `BUDGET_FUNDS_KAFKA_ENABLED` (`false`), `BUDGET_FUNDS_KAFKA_BOOTSTRAP_SERVERS`,
  `BUDGET_FUNDS_KAFKA_TOPIC`, `BUDGET_FUNDS_KAFKA_DEAD_LETTER_TOPIC`, `BUDGET_FUNDS_KAFKA_GROUP_ID`,
  `BUDGET_FUNDS_KAFKA_PAUSE_DURATION`. The outbox relay (`BUDGET_OUTBOX_RELAY_ENABLED`) publishes the outcome events.
- The three event contracts are not yet in `contracts/events` (AsyncAPI); the contract-package process owns that change.

## Scoped exceptions of this slice

- Funds saga exceptions (SCRUM-364): no synchronous `ReserveFunds` gRPC (docs 11_Contratos/02 vs ADR-0010: events
  only, decision pending), no `FundsReleased` compensation, no `ValidateBudgetLine`, no `ApplyApprovedExecution`,
  no incident-svc request path, no timeout or `PENDING` reconciliation, no per-source budget check beyond the line.
  `funds_commitment` also stores rejected decisions (state `REJECTED`) so a replay gets the same answer.

- GraphQL reads and the per-line, program, funding and assessment items of RF-BUDG-14: `BudgetPublished` carries no
  totals or lines, so the read model holds only the OVERVIEW publication record (without amounts) until the fact is
  enriched (additive contract change) or a snapshot API is used; lines cannot be queried yet. Release and execution of the funds saga (RF-BUDG-11/13): S3. Reforms (RF-BUDG-10), protected bags (05/06/07) and incident
  repairs (12): S4. Regulatory annexes and reports (RF-BUDG-17..22): out of this sprint.
- No RF-BUDG-04 check (sum of sources equals sum of destinations) yet, no accounting chart, no reopening of a closed
  year (the audited reopening of RF-BUDG-15), no withdrawal of a publication, the only inbox consumer is the funds saga.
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
publication, outbox lease, runtime role without DDL, application boot, funds reservation transaction, replay and
concurrency; needs Docker).
