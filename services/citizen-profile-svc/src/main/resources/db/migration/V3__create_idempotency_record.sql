-- SCRUM-221: idempotency of write commands (ADR-0010; docs/10_Datos/citizen-profile-svc.md,
-- idempotency_record). The key is (scope_key, operation, command_id): scope_key is the opaque
-- account reference of the caller. The request digest detects a reused command_id with other
-- content; result_version and changed (documentation extension, no personal data) let a replay
-- answer without a second effect. expires_at stays NULL until the retention policy is approved.
-- Applied migrations are never edited; recovery is roll-forward only.
CREATE TABLE idempotency_record (
    scope_key VARCHAR(160) NOT NULL,
    operation VARCHAR(80) NOT NULL,
    command_id UUID NOT NULL,
    request_digest CHAR(64) NOT NULL,
    resource_ref UUID,
    status VARCHAR(16) NOT NULL DEFAULT 'COMPLETED',
    result_version BIGINT NOT NULL,
    changed BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    CONSTRAINT pk_idempotency_record PRIMARY KEY (scope_key, operation, command_id),
    CONSTRAINT ck_idempotency_record_status CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_idempotency_record_result_version CHECK (result_version >= 1)
);

CREATE INDEX ix_idempotency_record_expires_at ON idempotency_record (expires_at);
CREATE INDEX ix_idempotency_record_status_created_at ON idempotency_record (status, created_at);
