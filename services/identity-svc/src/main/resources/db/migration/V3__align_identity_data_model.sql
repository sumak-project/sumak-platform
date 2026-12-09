-- SCRUM-64: expand V1/V2 towards the documented Identity data model.
-- Applied migrations are never edited; recovery is roll-forward only.

ALTER TABLE identity_account
    ALTER COLUMN issuer TYPE VARCHAR(255),
    ALTER COLUMN subject TYPE VARCHAR(255),
    ALTER COLUMN channel TYPE VARCHAR(16),
    ALTER COLUMN status TYPE VARCHAR(20),
    ALTER COLUMN status SET DEFAULT 'PENDING';

CREATE INDEX ix_identity_account_status_updated_at
    ON identity_account (status, updated_at DESC);

ALTER TABLE identity_person_link
    ALTER COLUMN staff_directory_ref TYPE VARCHAR(255),
    ALTER COLUMN proof_ref TYPE VARCHAR(160),
    ALTER COLUMN method TYPE VARCHAR(32);

ALTER TABLE institutional_role
    ALTER COLUMN code TYPE VARCHAR(48),
    ALTER COLUMN display_name TYPE VARCHAR(100);

ALTER TABLE role_assignment
    ALTER COLUMN role_code TYPE VARCHAR(48),
    ALTER COLUMN scope_type TYPE VARCHAR(24),
    ALTER COLUMN scope_ref TYPE VARCHAR(120);

CREATE INDEX ix_role_assignment_account_role_revoked
    ON role_assignment (account_id, role_code, revoked_at);

CREATE INDEX ix_role_assignment_scope
    ON role_assignment (scope_type, scope_ref);

ALTER TABLE identity_security_event
    ALTER COLUMN kind TYPE VARCHAR(40),
    ALTER COLUMN outcome TYPE VARCHAR(16),
    ALTER COLUMN reason_code TYPE VARCHAR(48);

CREATE INDEX ix_identity_security_event_account_occurred
    ON identity_security_event (account_id, occurred_at DESC);

CREATE INDEX ix_identity_security_event_kind_occurred
    ON identity_security_event (kind, occurred_at DESC);

-- Every event written before V3 belongs to the identity account aggregate and is a Kafka fact.
ALTER TABLE outbox_event
    ALTER COLUMN event_type TYPE VARCHAR(100),
    ADD COLUMN aggregate_type VARCHAR(60),
    ADD COLUMN destination VARCHAR(16),
    ADD COLUMN state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_attempt_at TIMESTAMPTZ,
    ADD COLUMN lease_until TIMESTAMPTZ;

UPDATE outbox_event
SET aggregate_type = 'identity_account',
    destination = 'KAFKA',
    state = CASE WHEN published_at IS NULL THEN 'PENDING' ELSE 'PUBLISHED' END;

ALTER TABLE outbox_event
    ALTER COLUMN aggregate_type SET NOT NULL,
    ALTER COLUMN destination SET NOT NULL,
    ADD CONSTRAINT ck_outbox_event_destination CHECK (destination IN ('KAFKA', 'RABBIT')),
    ADD CONSTRAINT ck_outbox_event_attempts CHECK (attempts >= 0),
    ADD CONSTRAINT uq_outbox_event_aggregate_delivery
        UNIQUE (aggregate_type, aggregate_ref, aggregate_version, event_type, destination);

CREATE INDEX ix_outbox_event_dispatch
    ON outbox_event (state, next_attempt_at, occurred_at);

CREATE INDEX ix_outbox_event_aggregate
    ON outbox_event (aggregate_type, aggregate_ref, aggregate_version);

-- Legacy inbox rows carry no producer or digest; they receive explicit placeholders.
ALTER TABLE inbox_event
    ADD COLUMN producer VARCHAR(80),
    ADD COLUMN payload_digest CHAR(64),
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'RECEIVED';

UPDATE inbox_event
SET producer = 'legacy',
    payload_digest = repeat('0', 64),
    status = CASE WHEN processed_at IS NULL THEN 'RECEIVED' ELSE 'PROCESSED' END;

ALTER TABLE inbox_event
    ALTER COLUMN producer SET NOT NULL,
    ALTER COLUMN payload_digest SET NOT NULL,
    ALTER COLUMN event_type DROP NOT NULL,
    DROP CONSTRAINT inbox_event_pkey,
    ADD CONSTRAINT inbox_event_pkey PRIMARY KEY (producer, event_id),
    ADD CONSTRAINT ck_inbox_event_digest CHECK (payload_digest ~ '^[0-9a-f]{64}$');

CREATE INDEX ix_inbox_event_status_received_at
    ON inbox_event (status, received_at);
