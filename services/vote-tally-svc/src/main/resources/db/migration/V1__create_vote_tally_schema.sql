-- SCRUM-398: write model of the sumak_vote_tally database, slice 1 (docs/10_Datos/vote-tally-svc.md).
-- Applied migrations are never edited; recovery is roll-forward only.
-- No foreign key reaches another service database; only counts and option references are stored.
-- Later slices add the remaining tables. SHA-256 columns are VARCHAR(64) with a length check
-- instead of CHAR(64) (SonarCloud rule plsql:CharVarchar; same values).

CREATE TABLE vote_tally_run (
    id UUID PRIMARY KEY,
    process_ref UUID NOT NULL,
    seal_version INTEGER NOT NULL,
    input_set_hash VARCHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    ballot_count BIGINT NOT NULL DEFAULT 0,
    algorithm_version VARCHAR(40) NOT NULL,
    error_code VARCHAR(60),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_vote_tally_run_input UNIQUE (process_ref, seal_version, algorithm_version),
    CONSTRAINT ck_vote_tally_run_seal_version CHECK (seal_version >= 1),
    CONSTRAINT ck_vote_tally_run_input_hash CHECK (char_length(input_set_hash) = 64),
    CONSTRAINT ck_vote_tally_run_ballot_count CHECK (ballot_count >= 0),
    CONSTRAINT ck_vote_tally_run_status CHECK (
        status IN ('PENDING', 'RUNNING', 'VERIFIED', 'FAILED', 'PUBLISHED'))
);

CREATE INDEX ix_vote_tally_run_status ON vote_tally_run (status, created_at);

CREATE TABLE vote_results_view (
    id UUID PRIMARY KEY,
    tally_run_id UUID NOT NULL REFERENCES vote_tally_run (id),
    option_ref UUID NOT NULL,
    territory_key VARCHAR(80) NOT NULL DEFAULT 'ALL',
    votes BIGINT NOT NULL,
    weighted_points BIGINT NOT NULL,
    publication_state VARCHAR(16) NOT NULL DEFAULT 'PRIVATE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_vote_results_view_option UNIQUE (tally_run_id, option_ref, territory_key),
    CONSTRAINT ck_vote_results_view_points CHECK (
        votes >= 0 AND votes <= weighted_points AND weighted_points <= 3 * votes),
    CONSTRAINT ck_vote_results_view_publication CHECK (publication_state IN ('PRIVATE', 'PUBLISHED'))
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
