-- SCRUM-337: publication slice of the sumak_works_write database (works data dictionary).
-- Applied migrations are never edited; recovery is roll-forward only.
-- Scoped exceptions of this slice: no geom column (no PostGIS until a location slice), no budget
-- snapshot columns (no budget facts yet), no contract, progress, carryover or media tables.

CREATE TABLE public_work (
    id UUID PRIMARY KEY,
    cup VARCHAR(80) NOT NULL,
    title VARCHAR(240) NOT NULL,
    description TEXT NOT NULL,
    program_ref UUID NOT NULL,
    budget_line_ref UUID NOT NULL,
    parish_ref UUID NOT NULL,
    sector_ref UUID,
    work_type VARCHAR(40) NOT NULL,
    fiscal_year SMALLINT NOT NULL,
    planned_start DATE NOT NULL,
    planned_end DATE NOT NULL,
    planned_amount NUMERIC(18,2) NOT NULL,
    physical_progress NUMERIC(5,2) NOT NULL DEFAULT 0,
    financial_progress NUMERIC(5,2) NOT NULL DEFAULT 0,
    status VARCHAR(24) NOT NULL DEFAULT 'DRAFT',
    published_at TIMESTAMPTZ,
    publication_version INTEGER NOT NULL DEFAULT 0,
    incident_ref UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_public_work_cup UNIQUE (cup),
    CONSTRAINT ck_public_work_dates CHECK (planned_end >= planned_start),
    CONSTRAINT ck_public_work_amount CHECK (planned_amount >= 0),
    CONSTRAINT ck_public_work_progress CHECK (
        physical_progress BETWEEN 0 AND 100 AND financial_progress BETWEEN 0 AND 100),
    CONSTRAINT ck_public_work_status CHECK (
        status IN ('DRAFT', 'PLANNED', 'IN_PROGRESS', 'COMPLETED', 'SUSPENDED')),
    CONSTRAINT ck_public_work_publication CHECK (
        (published_at IS NULL) = (publication_version = 0))
);

-- Keyset pagination of published works, with and without the parish filter.
CREATE INDEX ix_public_work_published
    ON public_work (published_at DESC, id DESC) WHERE published_at IS NOT NULL;
CREATE INDEX ix_public_work_parish_published
    ON public_work (parish_ref, published_at DESC, id DESC) WHERE published_at IS NOT NULL;

CREATE TABLE work_status_history (
    id UUID PRIMARY KEY,
    work_id UUID NOT NULL,
    previous_status VARCHAR(24),
    new_status VARCHAR(24) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    actor_ref UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_work_status_history_work FOREIGN KEY (work_id) REFERENCES public_work (id)
);

CREATE INDEX ix_work_status_history_work
    ON work_status_history (work_id, occurred_at DESC, id);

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

CREATE TABLE idempotency_record (
    scope_key VARCHAR(160) NOT NULL,
    operation VARCHAR(80) NOT NULL,
    command_id UUID NOT NULL,
    request_digest CHAR(64) NOT NULL,
    resource_ref UUID NOT NULL,
    -- The original answer, returned again on replay. No personal data.
    result_publication_version BIGINT NOT NULL,
    result_version BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'COMPLETED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    PRIMARY KEY (scope_key, operation, command_id)
);
