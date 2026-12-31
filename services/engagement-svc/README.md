# engagement-svc

Citizen-facing content authored by administrators (decision: `architecture/decisions/ADR-0026-engagement-svc-admin-authored-content.md`,
status `Proposed`). Slice 1 ([SCRUM-440](https://sumak-project.atlassian.net/browse/SCRUM-440)) delivers NEWS; slice 2
([SCRUM-443](https://sumak-project.atlassian.net/browse/SCRUM-443)) delivers MEETINGS and ACTAS (minutes); surveys follow as an additive slice. Database `sumak_engagement`. Synthetic data only. Not deployed to AWS; QA wiring is `NOT_RUN`.

## What exists (slice 1)

- Domain (framework-free): `NewsArticle` aggregate (DRAFT, PUBLISHED, ARCHIVED; `publishedAt` set on first publication; archived is final),
  `NewsContent` (tag, icon, title, excerpt, author as `LocalizedText`, ordered `NewsBlock` list of paragraph, quote, heading or bullet).
  Spanish is required, Kichwa optional per field (clients fall back to Spanish). Bounds: tag 60, icon `[a-z0-9-]{1,40}`, title 220,
  excerpt 500, author 120, block text 4000, at most 60 blocks. Publishing needs at least one block.
- Flyway `V1__create_engagement_schema.sql`: `news_article`, `news_block`, `outbox_event`, `inbox_event`, `idempotency_record`.
  Invariants are also CHECK/UNIQUE constraints. Migrations run with the `migration` profile as `engagement_owner`.
- Synthetic seed `db/seed/R__seed_synthetic_news.sql` (the five articles the citizen mock showed, es and ki): opt-in through
  `ENGAGEMENT_FLYWAY_LOCATIONS=classpath:db/migration,classpath:db/seed`; never set for QA or PROD. Idempotent, never overwrites admin edits.
- gRPC `sumak.engagement.v1.EngagementService` (`contracts/protobuf/engagement/v1/engagement_service.proto`): `CreateNews`, `UpdateNews`,
  `PublishNews`, `ArchiveNews` (idempotent by `command_id`, optimistic by `expected_version`), `ListNews`/`GetNews` (any status),
  `ListPublishedNews`/`GetPublishedNews` (PUBLISHED only). Only bff-admin calls it, with `ENGAGEMENT_GRPC_SERVICE_TOKEN`; empty refuses every call.
- Outbox: `NewsPublished`, `NewsArchived`, `NewsContentChanged` are written in the transaction of the change (reference and version only);
  no relay is wired yet, rows stay PENDING.
- ArchUnit: hexagonal, SOLID, CQRS separation (ADR-0014), logging, observability, no personal data. OpenTelemetry over OTLP only; JSON logs.
  Titles and texts are never logged.

## What exists (slice 2: meetings and actas)

- Domain: `Meeting` aggregate (DRAFT, PUBLISHED, CANCELLED; cancelled is final) with `MeetingContent` (tag, title, location as
  `LocalizedText`, `scheduledAt`, `urgent`; the citizen app composes the "when" line from date and place) and an optional `MeetingActa`
  (ordered text blocks, at most 60, and/or one media-svc file reference; at least one of the two). The acta stays private until
  `publishActa`; `Meeting.forCitizens()` drops an unpublished acta. Bounds: tag 60, title 220, location 200, block text 4000.
- Flyway `V2__create_meetings_schema.sql`: `meeting`, `meeting_acta_block`, `meeting_attendance` (PK meeting + opaque `attendee_ref`).
  The file reference is a plain UUID, never a foreign key. The seed `db/seed/R__seed_synthetic_meetings.sql` (the three meetings of the mock)
  uses the same opt-in location as the news seed; dates are relative to the first run so the demo always has upcoming meetings.
- gRPC additions (same `EngagementService`): `CreateMeeting`, `UpdateMeeting`, `PublishMeeting`, `CancelMeeting`, `SetMeetingActa`,
  `PublishMeetingActa` (idempotent by `command_id`, optimistic by `expected_version`), `ListMeetings`/`GetMeeting` (any status, whole acta),
  `ListPublishedMeetings`/`GetPublishedMeeting` (PUBLISHED only, upcoming soonest first then past ones, acta only once published, `attended`
  for the given `attendee_ref`) and `ConfirmMeetingAttendance` (naturally idempotent per meeting and attendee; counts once).
  bff-admin passes the verified token `sub` as `attendee_ref`; it is never logged and no name, document or location is stored.
- Outbox: `MeetingPublished`, `MeetingCancelled`, `MeetingContentChanged`, `MeetingActaChanged`, `MeetingActaPublished` (reference and
  version only). Attendance emits no event (high volume, no consumer yet). Attendance never changes the meeting `row_version`.
- GraphQL (`contracts/graphql/engagement-v1.graphqls`, served by bff-admin): citizens `meetings`, `meeting`, `confirmMeetingAttendance`;
  administrators `managedMeetings`, `managedMeeting`, `createMeeting`, `updateMeeting`, `publishMeeting`, `cancelMeeting`,
  `setMeetingActa`, `publishMeetingActa` behind `EngagementAdminGate`.

## Extending (surveys)

Add tables under the same Flyway history (`survey_*`), new application services and additive RPCs and GraphQL types; reuse the
idempotency store, outbox, `Digests`, the `EngagementAdminGate` in bff-admin and the seed location.

## Run

Environment: `ENGAGEMENT_DB_URL`, `ENGAGEMENT_DB_USERNAME`, `ENGAGEMENT_DB_PASSWORD`, `ENGAGEMENT_GRPC_PORT`, `ENGAGEMENT_GRPC_SERVICE_TOKEN`;
migration job: `ENGAGEMENT_DB_MIGRATION_USERNAME`, `ENGAGEMENT_DB_MIGRATION_PASSWORD`, `ENGAGEMENT_FLYWAY_LOCATIONS`. Local stack: `infra/local`.
