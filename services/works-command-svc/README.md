# works-command-svc

Works publication slice ([SCRUM-337](https://sumak-project.atlassian.net/browse/SCRUM-337)): `PublishWork` and the
list of published works over internal gRPC (`contracts/protobuf/works/v1/works_service.proto`). Publishing emits
`WorkPublished` (`contracts/events/works-v1.asyncapi.yaml`) through a transactional outbox. Nothing is deployed.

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
`WORKS_KAFKA_BOOTSTRAP_SERVERS`. The database bootstrap, image list and deployment wiring are not part of this slice.

## Synthetic seed data

Draft works for local and demo use are not applied by default. To load them, run the migration with `WORKS_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed`. Never set it in PROD.
