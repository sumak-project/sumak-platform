-- Slice 1 of the urna database sumak_vote_ballot: installed process snapshots and the standard
-- messaging tables. Applied migrations are never edited; recovery is roll-forward only.
-- No ballot, token, receipt or seal table yet. No column records who or when (no created_at, actor,
-- citizen or IP): the urna keeps nothing that could identify or order a voter.
-- SHA-256 columns are VARCHAR(64) with a length check instead of CHAR(64) (SonarCloud plsql:CharVarchar).

CREATE TABLE ballot_process_snapshot (
    process_id UUID PRIMARY KEY,
    rule_version VARCHAR(40) NOT NULL,
    protocol_version VARCHAR(40) NOT NULL,
    public_key BYTEA NOT NULL,
    snapshot_hash VARCHAR(64) NOT NULL,
    signature BYTEA NOT NULL,
    opens_at TIMESTAMPTZ NOT NULL,
    closes_at TIMESTAMPTZ NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'READY',
    sealed_version INTEGER,
    CONSTRAINT ck_ballot_process_snapshot_window CHECK (closes_at > opens_at),
    CONSTRAINT ck_ballot_process_snapshot_hash CHECK (char_length(snapshot_hash) = 64),
    CONSTRAINT ck_ballot_process_snapshot_state CHECK (state IN ('READY', 'OPEN', 'SEALED')),
    CONSTRAINT ck_ballot_process_snapshot_sealed CHECK ((state = 'SEALED') = (sealed_version IS NOT NULL)),
    CONSTRAINT ck_ballot_process_snapshot_sealed_version CHECK (sealed_version IS NULL OR sealed_version > 0)
);

CREATE TABLE ballot_option_snapshot (
    process_id UUID NOT NULL REFERENCES ballot_process_snapshot (process_id),
    option_ref UUID NOT NULL,
    territory_ref UUID,
    PRIMARY KEY (process_id, option_ref)
);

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

-- Command deduplication (ADR-0010). Holds only command ids and digests of process data, never a voter.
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
