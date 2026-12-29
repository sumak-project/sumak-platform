-- SCRUM-364: funds reservation step of the choreographed saga (ADR-0010).
-- Scoped exceptions: no ReserveFunds RPC and no FundsReleased compensation in this slice.

-- The consumer is the first user of the inbox and the table is still empty; it takes the shape of
-- the shared JdbcInbox (event id, event type, SHA-256 digest of the received bytes).
DROP TABLE inbox_event;

CREATE TABLE inbox_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(100) NOT NULL,
    payload_digest VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL
);

-- One decision per request_ref. A RESERVED row counts against budget_line.committed_amount; a
-- REJECTED row is kept so a replayed request gets the same answer (no cross-service FK on refs).
CREATE TABLE funds_commitment (
    commitment_id UUID PRIMARY KEY,
    request_ref UUID NOT NULL,
    line_ref UUID NOT NULL,
    source_kind VARCHAR(40) NOT NULL,
    source_ref UUID NOT NULL,
    amount NUMERIC(18,2) NOT NULL,
    state VARCHAR(16) NOT NULL,
    reason_code VARCHAR(40),
    version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_funds_commitment_request UNIQUE (request_ref),
    CONSTRAINT ck_funds_commitment_amount CHECK (amount > 0),
    CONSTRAINT ck_funds_commitment_state CHECK (state IN ('RESERVED', 'REJECTED')),
    CONSTRAINT ck_funds_commitment_reason CHECK ((state = 'REJECTED') = (reason_code IS NOT NULL)),
    CONSTRAINT ck_funds_commitment_version CHECK (version > 0)
);

CREATE INDEX ix_funds_commitment_line ON funds_commitment (line_ref, state);
