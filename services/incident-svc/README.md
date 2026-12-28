# incident-svc

Command module of `incident-svc`, first slice
([SCRUM-336](https://sumak-project.atlassian.net/browse/SCRUM-336)): citizens report and query their
own incidents. Contracts: [`contracts/incident`](../../contracts/incident/README.md). Design:
[ADR-0022](../../architecture/decisions/ADR-0022-event-based-incident-location-validation.md),
[ADR-0010](../../architecture/decisions/ADR-0010-saga-outbox-idempotency.md). Data dictionary:
`docs/10_Datos/incident-svc.md`.

## Behavior

- gRPC `ReportIncident`, `GetIncident`, `MyIncidents`, behind the service credential of the BFF,
  which supplies `account_ref`. Another account's incident is `NOT_FOUND`.
- A report is stored as `VALIDATING` with `IncidentReported` in the outbox, idempotent by
  `command_id` and by (account, `client_operation_id`). No call to `geo-svc`.
- `LocationValidated` / `LocationRejected` move it to `PENDING` / `REJECTED` and emit
  `IncidentStatusChanged`, with inbox deduplication. An incident never creates a work.
- The `IncidentReported` outbox row (the only one with GPS) is deleted as soon as the broker
  acknowledges it.

## Media references (SCRUM-376)

- `ReportIncidentRequest.media_ids` / `Incident.media_ids`: up to 5 distinct UUIDs of media-svc
  uploads, kept in order in `incident_media` (migration `V2`, no cross-service foreign key).
- The domain rejects more than 5, duplicates and null entries (`INVALID_ARGUMENT`). The media ids are
  part of the idempotency digest: replaying a command with other media is `ALREADY_EXISTS`
  (`IDEMPOTENCY_CONFLICT`). Reports without media keep their earlier digest.
- `IncidentReported` is unchanged (consumer geo-svc does not need media). Logs carry only
  `media_count`.
- Open gap: incident-svc does not verify that the media exist, are confirmed or belong to the
  reporter. That check needs a media-svc call or event and is not implemented.

## Operation

- Settings are the `INCIDENT_*` variables in `src/main/resources/application.yml`. The relay is off
  until `INCIDENT_OUTBOX_RELAY_ENABLED=true`; the consumer is off without
  `INCIDENT_KAFKA_BOOTSTRAP_SERVERS`.
- Topics are `{env}.` plus the configured name (AsyncAPI address by default), with `{env}` taken
  from `SUMAK_ENV` (`dev`, `qa`, `prod`; anything else is `dev`), as in `geo-svc`. The `*_TOPIC`
  variables must not include the prefix.
- Database `sumak_incident_write`, roles `incident_owner`, `incident_migration`,
  `incident_runtime`. The bootstrap must create the `postgis` extension with a superuser before the
  `migration` profile runs.
- A report still `VALIDATING` after 24 hours logs `VALIDATION_STALE` at `ERROR`. Its timeout or
  republication is not defined yet (required before production use).
- If the relay is off or the broker is down, unpublished rows keep the point past 24 hours.

## Not included

Assignment, later status transitions, media, authorized category catalog, age rules and any AWS
deploy. The local Compose stack runs the service (SCRUM-341, [infra/local](../../infra/local/README.md)).
QA deployment is prepared (SCRUM-342, [scripts/qa](../../scripts/qa/README.md)) and not yet run. `description` is limited to 4000 characters.
