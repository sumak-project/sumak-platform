# works-svc

Works publication slice ([SCRUM-337](https://sumak-project.atlassian.net/browse/SCRUM-337)): `PublishWork` and the
list of published works over internal gRPC (`contracts/protobuf/works/v1/works_service.proto`). Publishing emits
`WorkPublished` (`contracts/events/works-v1.asyncapi.yaml`) through a transactional outbox. Not deployed yet.

## Behavior

- Every call carries the caller's access token; `identity-svc` (`MyAdminIdentity`) validates it. Without
  `WORKS_IDENTITY_GRPC_TARGET` every call is refused.
- Publishing needs `WORKS_AND_FINANCE_ADMINISTRATOR` scoped `GLOBAL`, `GEO:<parish>` or `WORKS:<work>`; listing
  needs any institutional role.
- Only a `DRAFT` work can be published. `command_id` makes it idempotent per account; `expected_version` is
  checked under a row lock.

## Payment voucher and funds saga (SCRUM-364, choreography, ADR-0010)

`RegisterPaymentVoucher` (gRPC, additive in `works_service.proto`) registers a payment voucher on a **published** work:
`certificate_ref`, `work_ref`, `line_ref`, `request_ref`, `claimed_amount` (decimal string, positive, at most two
decimals). Same caller rules as `PublishWork`. State moves once: `PENDING_FUNDS` -> `FUNDS_RESERVED` | `FUNDS_REJECTED`.
Table `payment_voucher` (`V2`): unique `request_ref` (the idempotency key) and unique `certificate_ref`; the same
request replays the stored voucher, another content under the same key is `IDEMPOTENCY_CONFLICT`, a draft work is
`WORK_NOT_PUBLISHED` (`FAILED_PRECONDITION`).

- Out: `PaymentVoucherRegistered` through the transactional outbox, topic `sumak.works.payment-voucher-registered.v1`,
  key `certificateRef`, payload `eventId`, `occurredAt`, `aggregateId` (= certificate), `aggregateVersion`,
  `certificateRef`, `workRef`, `lineRef`, `requestRef`, `claimedAmount` (decimal string), `state`, `version`. It is
  exactly what `budget-svc` parses. The relay (`WORKS_OUTBOX_RELAY_ENABLED`) routes it by event type.
- In: `FundsReserved` (`sumak.budget.funds-reserved.v1`) and `FundsRejected` (`sumak.budget.funds-rejected.v1`),
  discriminated by `state`; answers about other `sourceKind` values are skipped. `ApplyFundsOutcomeService`, one
  transaction: voucher row lock, inbox dedupe by `event_id` (shared `JdbcInbox`, table `inbox_event`), state change.
  Replay of an event id has no second effect; an answer for an already decided voucher is `STALE` and ignored; an
  event id reused with other content, an unknown `requestRef` and a source or reserved amount that differ from the
  voucher go to the dead-letter topic (ids and digest only, never the payload; codes `EVENT_INTEGRITY`,
  `UNKNOWN_REQUEST`, `EVENT_MISMATCH`, `EVENT_MALFORMED`). A store failure pauses the partition; offsets commit
  manually. One span per record, OTLP only.
- Consumer variables (off by default): `WORKS_FUNDS_KAFKA_ENABLED` (`false`), `WORKS_FUNDS_KAFKA_BOOTSTRAP_SERVERS`,
  `WORKS_FUNDS_KAFKA_RESERVED_TOPIC`, `WORKS_FUNDS_KAFKA_REJECTED_TOPIC`, `WORKS_FUNDS_KAFKA_DEAD_LETTER_TOPIC`,
  `WORKS_FUNDS_KAFKA_GROUP_ID`, `WORKS_FUNDS_KAFKA_PAUSE_DURATION`.
- The event contracts are not yet in `contracts/events` (AsyncAPI); the contract-package process owns that change.
  Integration tests (`PaymentVoucherIT`, Testcontainers PostgreSQL) run in CI; they were NOT_RUN where Docker is absent.

## Scoped exceptions of this slice

- Funds saga (SCRUM-364): no `FundsReleased` compensation, no synchronous reserve RPC (events only, decision pending
  in ADR-0010 vs the gRPC table of docs 11_Contratos/02), no `approvePaymentVoucher` step, no payment execution, no
  check that `line_ref` is the work's own budget line (budget-svc rejects unknown or unpublished lines), no timeout
  or reconciliation of vouchers left in `PENDING_FUNDS`, no GraphQL mutation or query of vouchers.

No work creation (synthetic drafts come from the opt-in seed below), no geometry, budget, contract, progress or media data.

## Operation

Database `sumak_works_write` with `works_owner`, `works_migration` and `works_runtime` roles; migrate with the
`migration` profile (`WORKS_DB_MIGRATION_USERNAME`, `WORKS_DB_MIGRATION_PASSWORD`). Runtime variables:
`WORKS_DB_URL`, `WORKS_DB_USERNAME`, `WORKS_DB_PASSWORD`, `WORKS_OUTBOX_RELAY_ENABLED` (default `false`) and
`WORKS_KAFKA_BOOTSTRAP_SERVERS`. QA wiring ([SCRUM-361](https://sumak-project.atlassian.net/browse/SCRUM-361)): `sumak db-bootstrap` creates `sumak_works_write` (no PostGIS), `sumak deploy qa` renders `works-svc-env` with the identity gRPC target, and `config/qa/works-svc-values.yaml` plus the ECR repository and secret owner are in Terraform. No gRPC service token is needed because callers are validated by identity-svc. Nothing is applied: QA is off.

## Synthetic seed data

Draft works for local and demo use are not applied by default. To load them, run the migration with `WORKS_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed`. Never set it in PROD.
