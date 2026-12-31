-- SCRUM-440: write model of the sumak_engagement database, slice 1 (news). ADR-0026.
-- Applied migrations are never edited; recovery is roll-forward only.
-- Surveys and meetings add their own tables in later migrations (survey_*, meeting_*).
-- Spanish (*_es) is required; Kichwa (*_ki) is optional and falls back to Spanish in the clients.
-- No citizen identity, location or credential is stored here. No foreign key reaches another service database.

CREATE TABLE news_article (
    id UUID PRIMARY KEY,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    published_at TIMESTAMPTZ,
    tag_es VARCHAR(60) NOT NULL,
    tag_ki VARCHAR(60),
    icon VARCHAR(40) NOT NULL,
    title_es VARCHAR(220) NOT NULL,
    title_ki VARCHAR(220),
    excerpt_es VARCHAR(500) NOT NULL,
    excerpt_ki VARCHAR(500),
    author_es VARCHAR(120) NOT NULL,
    author_ki VARCHAR(120),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT ck_news_article_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    CONSTRAINT ck_news_article_published CHECK (status <> 'PUBLISHED' OR published_at IS NOT NULL),
    CONSTRAINT ck_news_article_icon CHECK (icon ~ '^[a-z0-9-]{1,40}$'),
    CONSTRAINT ck_news_article_title CHECK (char_length(btrim(title_es)) > 0),
    CONSTRAINT ck_news_article_row_version CHECK (row_version > 0)
);

CREATE INDEX ix_news_article_status_published ON news_article (status, published_at DESC);

CREATE TABLE news_block (
    id UUID PRIMARY KEY,
    article_id UUID NOT NULL REFERENCES news_article (id) ON DELETE CASCADE,
    position INTEGER NOT NULL,
    kind VARCHAR(16) NOT NULL,
    text_es VARCHAR(4000) NOT NULL,
    text_ki VARCHAR(4000),
    CONSTRAINT uq_news_block_position UNIQUE (article_id, position),
    CONSTRAINT ck_news_block_kind CHECK (kind IN ('PARAGRAPH', 'QUOTE', 'HEADING', 'BULLET')),
    CONSTRAINT ck_news_block_position CHECK (position >= 0),
    CONSTRAINT ck_news_block_text CHECK (char_length(btrim(text_es)) > 0)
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
