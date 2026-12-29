# media-svc

Write model of the media service ([SCRUM-371](https://sumak-project.atlassian.net/browse/SCRUM-371), slice S1):
`CreateUploadIntent` and `ConfirmMediaUpload` over internal gRPC (`contracts/protobuf/media/v1/media_service.proto`).
Binaries never pass through this service. Not deployed to AWS. Slice S2 ([SCRUM-372](https://sumak-project.atlassian.net/browse/SCRUM-372)) adds the S3 storage adapter.

## Behavior

- Every call carries the caller's access token; `identity-svc` (`MyAdminIdentity`) validates it. Without
  `MEDIA_IDENTITY_GRPC_TARGET` every call is refused.
- `CreateUploadIntent`: the resource kind (`INCIDENT`, `WORK`, `REPORT`, `REGISTRY`), content type and size are
  validated against configured limits, then a `PENDING` media object and an `ISSUED` intent are stored with the
  idempotency record in one transaction. The `StorageGateway` port then returns an opaque upload target. Idempotent by
  `command_id` per account: a replay returns the same `media_id` and `intent_id` with a freshly issued target; the same
  `command_id` with other content is `IDEMPOTENCY_CONFLICT`; a replay after expiry is `INTENT_NOT_ACTIVE`.
- `ConfirmMediaUpload`: only the account that requested the intent. The port inspects the stored object (size, SHA-256,
  content type). A match moves the media `PENDING -> UPLOADED -> QUARANTINED` and writes `MediaUploadConfirmed`; a
  mismatch moves it to `REJECTED` and writes `MediaRejected` with `reason_code` (`CHECKSUM_MISMATCH`, `SIZE_MISMATCH`,
  `TYPE_MISMATCH`). A missing object is `OBJECT_NOT_UPLOADED` and changes nothing. State, idempotency record and
  outbox row commit together.
- Roles (scope is not evaluated yet because the resource is unknown at upload time): `INCIDENT` needs the incidents
  operator, `WORK` the works and finance administrator, `REPORT` the social communication role, `REGISTRY` the super
  administrator; the super administrator may upload any kind.

## Defaults chosen for documentation ambiguities (to confirm)

- Status vocabulary `READY` (docs/10_Datos), not `ACCEPTED` (docs/11 matrix). Only the processing slice will set it.
- Events `MediaUploaded` / `MediaRejected` / `MediaExpired` (docs/11 file 01). `MediaUploaded` (READY after validation)
  and `MediaExpired` belong to later slices. This slice adds the internal fact `MediaUploadConfirmed` (quarantined, waiting
  for validation); it is not a documented contract yet and no relay publishes it (rows stay `PENDING`).
- Limits (RF-MEDIA-04) are configuration `MEDIA_UPLOAD_LIMITS` (`KIND:content/type=bytes,...`): citizen photo 5 MB
  (`INCIDENT`), work photo 10 MB, PDF 25 MB, audio 50 MB (`REPORT`). The mapping of audio and PDF to kinds is an
  assumption. The "5 photos per report" count needs the owner resource and is not enforced here.
- Presigned URLs are never persisted or logged: the port returns an opaque `UploadTarget` whose `toString` is redacted.
- Upload TTL `MEDIA_UPLOAD_TTL` default `PT300S` (value decided later). EXIF policy `MEDIA_EXIF_POLICY` is only a
  configuration value now (RF-MEDIA-06 strips publication copies, RF-WORKS-11 needs capture data in the owner context).
- The `CITIZEN` role may upload `INCIDENT` evidence only (see `AuthorizeMediaAccessService`); every other resource kind
  needs an institutional role. Citizens reach it through the bff-admin GraphQL operations `createUploadIntent`,
  `confirmMediaUpload` and `refreshUploadIntent` (SCRUM-375).
- Without `MEDIA_S3_BUCKETS` the default `StorageGateway` refuses every call (`STORAGE_UNAVAILABLE`). Confirmation inspects storage inside the transaction (a head call).

## Storage adapter (S2, SCRUM-372)

Package `adapter.out.s3` is the only code that touches the AWS SDK (ArchUnit `StorageArchitectureTest`). It is wired
only when `MEDIA_S3_BUCKETS` (`CLASS=bucket,...`, class `PRIVATE` today) is set. Variables: `MEDIA_S3_REGION`,
`MEDIA_S3_ENDPOINT` (S3-compatible local store only, e.g. LocalStack), `MEDIA_S3_PATH_STYLE`, `MEDIA_S3_SSE` (empty = bucket
default encryption, `AES256` or `aws:kms`; when set, the client must also send `x-amz-server-side-encryption`),
`MEDIA_S3_KMS_KEY_ID`, `MEDIA_S3_DOWNLOAD_TTL` (`PT300S`), `MEDIA_S3_TIMEOUT`, `MEDIA_S3_FAILURE_THRESHOLD`,
`MEDIA_S3_OPEN_DURATION`. Credentials come from the SDK default chain (pod role in AWS; `AWS_ACCESS_KEY_ID` and
`AWS_SECRET_ACCESS_KEY` only for a local store).

- Upload: presigned PUT that signs content type, exact length and SHA-256. The client must send `Content-Type` and
  `x-amz-checksum-sha256` (base64 of the digest it declared); S3 rejects another body. The opaque target is the URL only,
  because the proto has no headers field (open decision: add one, or document the headers in the contract).
- Confirm: HEAD with checksum mode returns size, SHA-256 (hex) and type; a missing object is empty, no checksum never
  matches. Version is the S3 version id, or the ETag when the bucket is not versioned.
- Port additions: `issueDownloadTarget` (presigned GET, TTL from the caller) and `abort` (deletes an unconfirmed object).
  No use case calls them yet (download intent and the expiry job are later slices).
- HEAD and DELETE go through `libs/sumak-resilience` (timeout, circuit breaker; retry only for HEAD). Presigning is
  local computation. URLs, keys and SDK messages are never logged (tested).
- Integration test `S3StorageGatewayLocalStackIT` (Testcontainers LocalStack) covers real upload, verification, download, abort,
  a wrong checksum and an expired URL.

## Scoped exceptions of this slice

No Terraform or AWS calls, no download intent or `mediaStatus` query, no variants, access grants or inbox consumers (the tables exist),
no GraphQL or bff-admin wiring (the relay, expiry job and compose/QA wiring arrived in SCRUM-373 and SCRUM-374).

## Operation

Database `sumak_media` with `media_owner`, `media_migration` and `media_runtime` roles; migrate with the `migration`
profile (`MEDIA_DB_MIGRATION_USERNAME`, `MEDIA_DB_MIGRATION_PASSWORD`). Runtime variables: `MEDIA_DB_URL`,
`MEDIA_DB_USERNAME`, `MEDIA_DB_PASSWORD`, `MEDIA_GRPC_PORT`, `MEDIA_IDENTITY_GRPC_TARGET`,
`MEDIA_IDENTITY_GRPC_ALLOW_PLAINTEXT`, `MEDIA_UPLOAD_TTL`, `MEDIA_UPLOAD_LIMITS`, `MEDIA_EXIF_POLICY`.
Integration tests (`*IT`, Testcontainers PostgreSQL) run in CI.

## Validation, events and expiry (SCRUM-373)

- `CompleteMediaValidation` (gRPC) records the validation result: `QUARANTINED -> READY` (writes `MediaUploaded`) or
  `REJECTED` (writes `MediaRejected`). Idempotent by `task_id`. Authorization is a placeholder (super administrator only)
  until identity has a machine role. `RefreshUploadIntent` issues a new target for an expired or active intent.
  Citizens may upload `INCIDENT` photos (role mapping from identity still to verify); the 5-photo limit is enforced in incident-svc.
- Outbox relay: stored events are published to Kafka, one topic per event: `sumak.media.<kebab-event>.v1`
  (`sumak.media.media-upload-confirmed.v1`, `...media-uploaded.v1`, `...media-rejected.v1`, `...media-expired.v1`).
  Delivery is at least once; rows stay `PENDING` until acknowledged.
- Expiry sweep: expired `ISSUED` intents (older than the grace period) are marked expired, the unconfirmed object is aborted and `MediaExpired` is written.
- Variables (all off or empty by default): `MEDIA_OUTBOX_RELAY_ENABLED` (`false`), `MEDIA_KAFKA_BOOTSTRAP_SERVERS`,
  `MEDIA_EXPIRY_ENABLED` (`false`), `MEDIA_EXPIRY_GRACE` (`PT1H`), `MEDIA_EXPIRY_DELAY` (`PT5M`), `MEDIA_EXPIRY_BATCH_SIZE` (`50`).
- Migration `V2__media_capture_metadata.sql` adds capture metadata.

## Contract and wiring (SCRUM-374)

- Facts are described in `contracts/events/media-v1.asyncapi.yaml` (four channels `sumak.media.<kebab-event>.v1`, Kafka key
  `mediaRef`; `MediaUploaded` carries `status`, the others `state`). Routed to `:services:media-svc` in `config/ci/path-routing.json`.
- Local: `infra/local/compose.yaml` runs `media-migration`, `media-svc`, `localstack` (S3 only) and `media-bucket-init`; database
  `sumak_media` comes from `business-db-init`. Roles `MEDIA_MIGRATION_PASSWORD` and `MEDIA_RUNTIME_PASSWORD` are in `.env.example`
  (local values only). The relay is on; `MEDIA_EXPIRY_ENABLED` stays `false` unless set.
- QA: `config/qa/media-svc-values.yaml`, headless gRPC service, ECR repository and database owner `media` (Terraform changes are
  not applied), `sumak deploy qa` writes the ConfigMap (identity target, relay on, Kafka) and migration Job. It sets no
  `MEDIA_S3_*` and no `MEDIA_EXPIRY_ENABLED`: uploads are refused (`STORAGE_UNAVAILABLE`) until a bucket and pod role are provisioned.
- No GraphQL or bff-admin wiring yet.
