-- SCRUM-362: write-model slice 1 of the sumak_budget_write database (budget data dictionary, Part A).
-- Applied migrations are never edited; recovery is roll-forward only.
-- Scoped exceptions of this slice: no accounting chart, reforms, protected allocations, commitments,
-- execution entries or regulatory snapshots; the classifier holds only what a line needs to
-- reference an item (synthetic seed is opt-in under db/seed).

CREATE TABLE fiscal_year (
    id UUID PRIMARY KEY,
    year SMALLINT NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    starts_on DATE NOT NULL,
    ends_on DATE NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_fiscal_year_year UNIQUE (year),
    CONSTRAINT ck_fiscal_year_year CHECK (year BETWEEN 2000 AND 2100),
    CONSTRAINT ck_fiscal_year_currency CHECK (currency = 'USD'),
    CONSTRAINT ck_fiscal_year_dates CHECK (
        starts_on = make_date(year, 1, 1) AND ends_on = make_date(year, 12, 31)),
    CONSTRAINT ck_fiscal_year_status CHECK (status IN ('DRAFT', 'CLOSED'))
);

CREATE TABLE budget_version (
    id UUID PRIMARY KEY,
    fiscal_year_id UUID NOT NULL,
    version INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    published_at TIMESTAMPTZ,
    approved_by_ref UUID,
    source_rule_ref UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_budget_version_fiscal_year FOREIGN KEY (fiscal_year_id) REFERENCES fiscal_year (id),
    CONSTRAINT uq_budget_version_number UNIQUE (fiscal_year_id, version),
    CONSTRAINT ck_budget_version_number CHECK (version > 0),
    CONSTRAINT ck_budget_version_status CHECK (status IN ('DRAFT', 'PUBLISHED')),
    CONSTRAINT ck_budget_version_publication CHECK ((published_at IS NULL) = (status = 'DRAFT'))
);

-- Keyset pagination of published versions.
CREATE INDEX ix_budget_version_published
    ON budget_version (published_at DESC, id DESC) WHERE published_at IS NOT NULL;

CREATE TABLE funding_source (
    id UUID PRIMARY KEY,
    fiscal_year_id UUID NOT NULL,
    code VARCHAR(40) NOT NULL,
    name VARCHAR(200) NOT NULL,
    kind VARCHAR(24) NOT NULL,
    estimated_amount NUMERIC(18,2) NOT NULL DEFAULT 0,
    collected_amount NUMERIC(18,2) NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_funding_source_fiscal_year FOREIGN KEY (fiscal_year_id) REFERENCES fiscal_year (id),
    CONSTRAINT uq_funding_source_code UNIQUE (fiscal_year_id, code),
    CONSTRAINT ck_funding_source_kind CHECK (kind IN ('TAX', 'NON_TAX', 'TRANSFER', 'OTHER')),
    CONSTRAINT ck_funding_source_amounts CHECK (estimated_amount >= 0 AND collected_amount >= 0)
);

CREATE TABLE budget_program (
    id UUID PRIMARY KEY,
    fiscal_year_id UUID NOT NULL,
    code VARCHAR(40) NOT NULL,
    name VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,
    parish_ref UUID,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_budget_program_fiscal_year FOREIGN KEY (fiscal_year_id) REFERENCES fiscal_year (id),
    CONSTRAINT uq_budget_program_code UNIQUE (fiscal_year_id, code),
    CONSTRAINT ck_budget_program_status CHECK (status IN ('DRAFT'))
);

CREATE INDEX ix_budget_program_parish ON budget_program (parish_ref, status);

CREATE TABLE classification_release (
    id UUID PRIMARY KEY,
    code VARCHAR(60) NOT NULL,
    effective_from DATE NOT NULL,
    source_uri VARCHAR(500) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_classification_release_code UNIQUE (code),
    CONSTRAINT ck_classification_release_status CHECK (status IN ('DRAFT', 'PUBLISHED'))
);

CREATE TABLE budget_classifier_item (
    id UUID PRIMARY KEY,
    release_id UUID NOT NULL,
    code VARCHAR(80) NOT NULL,
    label VARCHAR(240) NOT NULL,
    kind VARCHAR(20) NOT NULL,
    expense_group VARCHAR(24),
    nonfinancial BOOLEAN,
    parent_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_budget_classifier_item_release
        FOREIGN KEY (release_id) REFERENCES classification_release (id),
    CONSTRAINT uq_budget_classifier_item_code UNIQUE (release_id, code),
    -- A parent must belong to the same release.
    CONSTRAINT uq_budget_classifier_item_release_id UNIQUE (release_id, id),
    CONSTRAINT fk_budget_classifier_item_parent
        FOREIGN KEY (release_id, parent_id) REFERENCES budget_classifier_item (release_id, id),
    CONSTRAINT ck_budget_classifier_item_kind CHECK (kind IN ('INCOME', 'EXPENSE')),
    CONSTRAINT ck_budget_classifier_item_group CHECK (
        expense_group IS NULL OR expense_group IN ('CURRENT', 'CAPITAL', 'INVESTMENT', 'OTHER'))
);

CREATE TABLE budget_line (
    id UUID PRIMARY KEY,
    budget_version_id UUID NOT NULL,
    program_id UUID NOT NULL,
    classifier_item_id UUID NOT NULL,
    funding_source_id UUID NOT NULL,
    initial_amount NUMERIC(18,2) NOT NULL DEFAULT 0,
    codified_amount NUMERIC(18,2) NOT NULL DEFAULT 0,
    committed_amount NUMERIC(18,2) NOT NULL DEFAULT 0,
    accrued_amount NUMERIC(18,2) NOT NULL DEFAULT 0,
    paid_amount NUMERIC(18,2) NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT fk_budget_line_version FOREIGN KEY (budget_version_id) REFERENCES budget_version (id),
    CONSTRAINT fk_budget_line_program FOREIGN KEY (program_id) REFERENCES budget_program (id),
    CONSTRAINT fk_budget_line_classifier
        FOREIGN KEY (classifier_item_id) REFERENCES budget_classifier_item (id),
    CONSTRAINT fk_budget_line_source FOREIGN KEY (funding_source_id) REFERENCES funding_source (id),
    CONSTRAINT uq_budget_line_key
        UNIQUE (budget_version_id, program_id, classifier_item_id, funding_source_id),
    CONSTRAINT ck_budget_line_status CHECK (status IN ('ACTIVE')),
    CONSTRAINT ck_budget_line_non_negative CHECK (
        initial_amount >= 0 AND codified_amount >= 0 AND committed_amount >= 0
        AND accrued_amount >= 0 AND paid_amount >= 0),
    -- RF-BUDG-09: paid <= accrued <= committed <= codified (the domain checks it first).
    CONSTRAINT ck_budget_line_invariant CHECK (
        paid_amount <= accrued_amount AND accrued_amount <= committed_amount
        AND committed_amount <= codified_amount)
);

CREATE INDEX ix_budget_line_version_program ON budget_line (budget_version_id, program_id);
CREATE INDEX ix_budget_line_source_classifier ON budget_line (funding_source_id, classifier_item_id);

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

-- Deduplication of consumed facts; the first consumer arrives in a later slice.
CREATE TABLE inbox_event (
    producer VARCHAR(80) NOT NULL,
    event_id UUID NOT NULL,
    schema_version INTEGER NOT NULL,
    payload_digest VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ,
    status VARCHAR(16) NOT NULL DEFAULT 'RECEIVED',
    PRIMARY KEY (producer, event_id),
    CONSTRAINT ck_inbox_event_schema_version CHECK (schema_version > 0),
    CONSTRAINT ck_inbox_event_status CHECK (status IN ('RECEIVED', 'PROCESSED', 'QUARANTINED'))
);

CREATE INDEX ix_inbox_event_status ON inbox_event (status, received_at);

CREATE TABLE idempotency_record (
    scope_key VARCHAR(160) NOT NULL,
    operation VARCHAR(80) NOT NULL,
    command_id UUID NOT NULL,
    request_digest VARCHAR(64) NOT NULL,
    resource_ref UUID NOT NULL,
    -- The original answer, returned again on replay. No personal data.
    result_version BIGINT NOT NULL,
    result_sequence BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'COMPLETED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    PRIMARY KEY (scope_key, operation, command_id)
);
