-- SCRUM-223: transactional outbox of NotificationCreated / NotificationRead (ADR-0010), payload
-- digest of the consumer inbox (same event id with another payload is rejected) and the CANCELLED
-- delivery status (external deliveries cancelled when an account is suspended).
-- The outbox payload is the contract envelope and carries no personal data.
-- Applied migrations are never edited; recovery is roll-forward only.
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

-- SHA-256 (lowercase hex) of the canonical event; NULL for rows recorded before this migration.
ALTER TABLE inbox_event ADD COLUMN payload_digest CHAR(64);
ALTER TABLE inbox_event
    ADD CONSTRAINT ck_inbox_event_payload_digest
        CHECK (payload_digest IS NULL OR payload_digest ~ '^[0-9a-f]{64}$');

ALTER TABLE notification_delivery DROP CONSTRAINT ck_notification_delivery_status;
ALTER TABLE notification_delivery
    ADD CONSTRAINT ck_notification_delivery_status
        CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'UNKNOWN', 'CANCELLED'));
