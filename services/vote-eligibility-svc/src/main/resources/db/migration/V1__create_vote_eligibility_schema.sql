-- SCRUM-397: write model of the sumak_vote_eligibility database (docs/10_Datos/vote-eligibility-svc.md), slice 1.
-- Applied migrations are never edited; recovery is roll-forward only.
-- In this slice: vote_process, vote_option, outbox_event, inbox_event, idempotency_record. The eligibility,
-- participation and credential tables (voter-related) arrive with their own slices and migrations.
-- No voter identity, location or ballot data is stored here. No foreign key reaches another service database:
-- rule_ref, program_ref, parish_ref and territory_version_ref are opaque UUIDs, not validated in this slice.

CREATE TABLE vote_process (
    id UUID PRIMARY KEY,
    title VARCHAR(220) NOT NULL,
    opens_at TIMESTAMPTZ NOT NULL,
    closes_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    rule_ref UUID NOT NULL,
    protocol_version VARCHAR(40) NOT NULL,
    territory_version_ref UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT ck_vote_process_window CHECK (closes_at > opens_at),
    CONSTRAINT ck_vote_process_status CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED')),
    CONSTRAINT ck_vote_process_title CHECK (char_length(btrim(title)) > 0),
    CONSTRAINT ck_vote_process_row_version CHECK (row_version > 0)
);

CREATE INDEX ix_vote_process_status_opens ON vote_process (status, opens_at);

CREATE TABLE vote_option (
    id UUID PRIMARY KEY,
    process_id UUID NOT NULL REFERENCES vote_process (id),
    program_ref UUID NOT NULL,
    parish_ref UUID,
    display_label VARCHAR(200) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_vote_option_program UNIQUE (process_id, program_ref),
    CONSTRAINT ck_vote_option_label CHECK (char_length(btrim(display_label)) > 0)
);

CREATE INDEX ix_vote_option_process ON vote_option (process_id, enabled);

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
