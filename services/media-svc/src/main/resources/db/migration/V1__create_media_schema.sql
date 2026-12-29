-- SCRUM-371: write model of the sumak_media database (docs/10_Datos/media-svc.md).
-- Applied migrations are never edited; recovery is roll-forward only.
-- No object URL or signature is ever stored: upload and download targets are issued on demand.
-- SHA-256 columns are VARCHAR(64) with a length check instead of CHAR(64) in the data dictionary (SonarCloud rule plsql:CharVarchar; same values).

CREATE TABLE media_object (
    id UUID PRIMARY KEY,
    owner_ref UUID NOT NULL,
    resource_kind VARCHAR(40) NOT NULL,
    object_key VARCHAR(512) NOT NULL,
    bucket_class VARCHAR(24) NOT NULL,
    object_version VARCHAR(200),
    content_type VARCHAR(120) NOT NULL,
    size_bytes BIGINT NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    classification VARCHAR(24) NOT NULL DEFAULT 'PRIVATE',
    approved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_media_object_key UNIQUE (bucket_class, object_key),
    CONSTRAINT ck_media_object_size CHECK (size_bytes >= 0),
    CONSTRAINT ck_media_object_sha256 CHECK (char_length(sha256) = 64),
    CONSTRAINT ck_media_object_resource_kind CHECK (
        resource_kind IN ('INCIDENT', 'WORK', 'REPORT', 'REGISTRY')),
    CONSTRAINT ck_media_object_status CHECK (
        status IN ('PENDING', 'UPLOADED', 'QUARANTINED', 'READY', 'REJECTED', 'DELETED')),
    CONSTRAINT ck_media_object_classification CHECK (
        classification IN ('PUBLIC_APPROVED', 'PRIVATE', 'RESTRICTED'))
);

CREATE INDEX ix_media_object_owner ON media_object (owner_ref, status, created_at DESC);
CREATE INDEX ix_media_object_status ON media_object (status, created_at);

CREATE TABLE media_upload_intent (
    id UUID PRIMARY KEY,
    media_id UUID NOT NULL,
    requested_by_ref UUID NOT NULL,
    expected_size BIGINT NOT NULL,
    expected_type VARCHAR(120) NOT NULL,
    expected_sha256 VARCHAR(64) NOT NULL,
    multipart_upload_ref VARCHAR(200),
    expires_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ISSUED',
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_media_upload_intent_media FOREIGN KEY (media_id) REFERENCES media_object (id),
    CONSTRAINT ck_media_upload_intent_size CHECK (expected_size > 0),
    CONSTRAINT ck_media_upload_intent_sha256 CHECK (char_length(expected_sha256) = 64),
    CONSTRAINT ck_media_upload_intent_status CHECK (
        status IN ('ISSUED', 'CONFIRMED', 'EXPIRED', 'ABORTED'))
);

CREATE INDEX ix_media_upload_intent_media ON media_upload_intent (media_id, status);
CREATE INDEX ix_media_upload_intent_expiry ON media_upload_intent (status, expires_at);

CREATE TABLE media_variant (
    id UUID PRIMARY KEY,
    media_id UUID NOT NULL,
    kind VARCHAR(32) NOT NULL,
    object_key VARCHAR(512) NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    size_bytes BIGINT NOT NULL,
    content_type VARCHAR(120) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_media_variant_media FOREIGN KEY (media_id) REFERENCES media_object (id),
    CONSTRAINT uq_media_variant_kind UNIQUE (media_id, kind),
    CONSTRAINT uq_media_variant_key UNIQUE (object_key),
    CONSTRAINT ck_media_variant_size CHECK (size_bytes >= 0)
);

CREATE TABLE media_access_grant (
    id UUID PRIMARY KEY,
    media_id UUID NOT NULL,
    principal_ref UUID NOT NULL,
    resource_kind VARCHAR(40) NOT NULL,
    resource_ref UUID NOT NULL,
    purpose VARCHAR(32) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_media_access_grant_media FOREIGN KEY (media_id) REFERENCES media_object (id)
);

CREATE INDEX ix_media_access_grant_principal
    ON media_access_grant (media_id, principal_ref, expires_at);
CREATE INDEX ix_media_access_grant_resource ON media_access_grant (resource_kind, resource_ref);

CREATE TABLE outbox_event (
    event_id UUID PRIMARY KEY,
    aggregate_type VARCHAR(60) NOT NULL,
    aggregate_ref UUID NOT NULL,
    aggregate_version BIGINT NOT NULL,
    event_type VARCHAR(100) NOT NULL,
    schema_version INTEGER NOT NULL,
    destination VARCHAR(16) NOT NULL,
    payload JSONB NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ,
    lease_until TIMESTAMPTZ,
    published_at TIMESTAMPTZ,
    CONSTRAINT uq_outbox_event_aggregate_delivery
        UNIQUE (aggregate_type, aggregate_ref, aggregate_version, event_type, destination),
    CONSTRAINT ck_outbox_event_aggregate_version CHECK (aggregate_version > 0),
    CONSTRAINT ck_outbox_event_schema_version CHECK (schema_version > 0),
    CONSTRAINT ck_outbox_event_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_outbox_event_destination CHECK (destination IN ('KAFKA', 'RABBIT'))
);

CREATE INDEX ix_outbox_event_dispatch ON outbox_event (state, next_attempt_at, occurred_at);

CREATE TABLE inbox_event (
    producer VARCHAR(80) NOT NULL,
    event_id UUID NOT NULL,
    schema_version INTEGER NOT NULL,
    payload_digest VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at TIMESTAMPTZ,
    status VARCHAR(16) NOT NULL DEFAULT 'RECEIVED',
    PRIMARY KEY (producer, event_id)
);

CREATE TABLE idempotency_record (
    scope_key VARCHAR(160) NOT NULL,
    operation VARCHAR(80) NOT NULL,
    command_id UUID NOT NULL,
    request_digest VARCHAR(64) NOT NULL,
    -- The upload intent the command created or confirmed; the answer is rebuilt from it.
    resource_ref UUID,
    -- Outcome code of a command that can end in a rejection (for example SIZE_MISMATCH).
    result_code VARCHAR(40),
    status VARCHAR(16) NOT NULL DEFAULT 'COMPLETED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    PRIMARY KEY (scope_key, operation, command_id)
);
