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

## Scoped exceptions of this slice

No work creation (synthetic drafts come from the opt-in seed below), no geometry, budget, contract, progress or media data.

## Operation

Database `sumak_works_write` with `works_owner`, `works_migration` and `works_runtime` roles; migrate with the
`migration` profile (`WORKS_DB_MIGRATION_USERNAME`, `WORKS_DB_MIGRATION_PASSWORD`). Runtime variables:
`WORKS_DB_URL`, `WORKS_DB_USERNAME`, `WORKS_DB_PASSWORD`, `WORKS_OUTBOX_RELAY_ENABLED` (default `false`) and
`WORKS_KAFKA_BOOTSTRAP_SERVERS`. QA wiring ([SCRUM-361](https://sumak-project.atlassian.net/browse/SCRUM-361)): `sumak db-bootstrap` creates `sumak_works_write` (no PostGIS), `sumak deploy qa` renders `works-svc-env` with the identity gRPC target, and `config/qa/works-svc-values.yaml` plus the ECR repository and secret owner are in Terraform. No gRPC service token is needed because callers are validated by identity-svc. Nothing is applied: QA is off.

## Synthetic seed data

Draft works for local and demo use are not applied by default. To load them, run the migration with `WORKS_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed`. Never set it in PROD.
