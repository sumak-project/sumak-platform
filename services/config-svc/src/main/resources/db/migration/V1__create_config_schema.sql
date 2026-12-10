-- SCRUM-89: schema of the owning sumak_config database (CFG data dictionary).
-- Applied migrations are never edited; recovery is roll-forward only.

-- Trusted extension: the database owner can create it. Needed to compare uuid in a GiST index.
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE configuration_parameter (
    id UUID PRIMARY KEY,
    key VARCHAR(100) NOT NULL,
    description VARCHAR(500) NOT NULL,
    value_type VARCHAR(24) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_configuration_parameter_key UNIQUE (key)
);

CREATE TABLE configuration_revision (
    id UUID PRIMARY KEY,
    parameter_id UUID NOT NULL,
    version INTEGER NOT NULL,
    value JSONB NOT NULL,
    effective_from TIMESTAMPTZ NOT NULL,
    effective_until TIMESTAMPTZ,
    state VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    approved_by_ref UUID,
    approved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_configuration_revision_parameter
        FOREIGN KEY (parameter_id) REFERENCES configuration_parameter (id),
    CONSTRAINT uq_configuration_revision_version UNIQUE (parameter_id, version),
    CONSTRAINT ck_configuration_revision_version CHECK (version > 0),
    CONSTRAINT ck_configuration_revision_interval
        CHECK (effective_until IS NULL OR effective_until > effective_from),
    CONSTRAINT ck_configuration_revision_state
        CHECK (state IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED')),
    -- Published intervals are half-open [from, until); a NULL end is unbounded.
    CONSTRAINT ex_configuration_revision_published_overlap EXCLUDE USING gist (
        parameter_id WITH =,
        tstzrange(effective_from, effective_until, '[)') WITH &&
    ) WHERE (state = 'PUBLISHED')
);

CREATE INDEX ix_configuration_revision_parameter_effective
    ON configuration_revision (parameter_id, effective_from DESC);

CREATE INDEX ix_configuration_revision_state_effective
    ON configuration_revision (state, effective_from);

CREATE TABLE policy_rule_version (
    id UUID PRIMARY KEY,
    rule_code VARCHAR(80) NOT NULL,
    version INTEGER NOT NULL,
    source_ref VARCHAR(500) NOT NULL,
    effective_from DATE NOT NULL,
    effective_until DATE,
    parameters JSONB NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    approved_by_ref UUID,
    approved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_policy_rule_version UNIQUE (rule_code, version),
    CONSTRAINT ck_policy_rule_version_dates
        CHECK (effective_until IS NULL OR effective_until >= effective_from)
);

CREATE INDEX ix_policy_rule_version_code_effective
    ON policy_rule_version (rule_code, effective_from DESC);

CREATE INDEX ix_policy_rule_version_state_effective
    ON policy_rule_version (state, effective_from);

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

CREATE INDEX ix_outbox_event_dispatch
    ON outbox_event (state, next_attempt_at, occurred_at);

CREATE INDEX ix_outbox_event_aggregate
    ON outbox_event (aggregate_type, aggregate_ref, aggregate_version);

CREATE TABLE inbox_event (
    producer VARCHAR(80) NOT NULL,
    event_id UUID NOT NULL,
    schema_version INTEGER NOT NULL,
    payload_digest CHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ,
    status VARCHAR(16) NOT NULL DEFAULT 'RECEIVED',
    PRIMARY KEY (producer, event_id),
    CONSTRAINT ck_inbox_event_schema_version CHECK (schema_version > 0)
);

CREATE INDEX ix_inbox_event_status_received_at
    ON inbox_event (status, received_at);

CREATE TABLE idempotency_record (
    scope_key VARCHAR(160) NOT NULL,
    operation VARCHAR(80) NOT NULL,
    command_id UUID NOT NULL,
    request_digest CHAR(64) NOT NULL,
    resource_ref UUID,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    PRIMARY KEY (scope_key, operation, command_id)
);

CREATE INDEX ix_idempotency_record_expires_at
    ON idempotency_record (expires_at);

CREATE INDEX ix_idempotency_record_status_created_at
    ON idempotency_record (status, created_at);
