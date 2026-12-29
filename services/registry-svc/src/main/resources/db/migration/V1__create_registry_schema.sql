-- SCRUM-378: write model of the sumak_registry database (docs/10_Datos/registry-svc.md).
-- Applied migrations are never edited; recovery is roll-forward only.
-- The eligibility-validation table is out of this slice. No foreign key reaches another service database.
-- SHA-256/HMAC columns are VARCHAR(64) with a length check instead of CHAR(64) in the data dictionary (SonarCloud rule plsql:CharVarchar; same values).

CREATE TABLE registry_import_batch (
    id UUID PRIMARY KEY,
    source_system VARCHAR(80) NOT NULL,
    external_key VARCHAR(120) NOT NULL,
    object_ref UUID NOT NULL,
    digest VARCHAR(64) NOT NULL,
    effective_date DATE NOT NULL,
    row_count INTEGER NOT NULL DEFAULT 0,
    accepted_count INTEGER NOT NULL DEFAULT 0,
    rejected_count INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'RECEIVED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_registry_import_batch_source UNIQUE (source_system, external_key),
    CONSTRAINT ck_registry_import_batch_digest CHECK (char_length(digest) = 64),
    CONSTRAINT ck_registry_import_batch_row_count CHECK (row_count >= 0),
    CONSTRAINT ck_registry_import_batch_accepted CHECK (accepted_count >= 0),
    CONSTRAINT ck_registry_import_batch_rejected CHECK (rejected_count >= 0),
    CONSTRAINT ck_registry_import_batch_total CHECK (accepted_count + rejected_count <= row_count),
    CONSTRAINT ck_registry_import_batch_status CHECK (
        status IN ('RECEIVED', 'VALIDATED', 'ACTIVE', 'REJECTED'))
);

CREATE INDEX ix_registry_import_batch_status ON registry_import_batch (status, created_at);
CREATE INDEX ix_registry_import_batch_effective ON registry_import_batch (effective_date DESC);

CREATE TABLE registry_record (
    id UUID PRIMARY KEY,
    batch_id UUID NOT NULL REFERENCES registry_import_batch (id),
    document_hmac VARCHAR(64) NOT NULL,
    document_cipher BYTEA NOT NULL,
    name_cipher BYTEA NOT NULL,
    birth_date DATE NOT NULL,
    parish_ref UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    valid_from DATE NOT NULL,
    valid_until DATE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_registry_record_document UNIQUE (batch_id, document_hmac),
    CONSTRAINT ck_registry_record_hmac CHECK (char_length(document_hmac) = 64),
    CONSTRAINT ck_registry_record_window CHECK (valid_until IS NULL OR valid_until >= valid_from),
    CONSTRAINT ck_registry_record_status CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

CREATE INDEX ix_registry_record_document ON registry_record (document_hmac, batch_id);
CREATE INDEX ix_registry_record_parish ON registry_record (parish_ref, status);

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
CREATE INDEX ix_outbox_event_aggregate ON outbox_event (aggregate_type, aggregate_ref, aggregate_version);

CREATE TABLE inbox_event (
    producer VARCHAR(80) NOT NULL,
    event_id UUID NOT NULL,
    schema_version INTEGER NOT NULL,
    payload_digest VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    processed_at TIMESTAMPTZ,
    status VARCHAR(16) NOT NULL DEFAULT 'RECEIVED',
    PRIMARY KEY (producer, event_id),
    CONSTRAINT ck_inbox_event_schema_version CHECK (schema_version > 0)
);

CREATE INDEX ix_inbox_event_status ON inbox_event (status, received_at);

CREATE TABLE idempotency_record (
    scope_key VARCHAR(160) NOT NULL,
    operation VARCHAR(80) NOT NULL,
    command_id UUID NOT NULL,
    request_digest VARCHAR(64) NOT NULL,
    resource_ref UUID,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    PRIMARY KEY (scope_key, operation, command_id)
);

CREATE INDEX ix_idempotency_record_expiry ON idempotency_record (expires_at);
CREATE INDEX ix_idempotency_record_status ON idempotency_record (status, created_at);
