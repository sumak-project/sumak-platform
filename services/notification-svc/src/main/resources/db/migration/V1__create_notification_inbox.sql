-- SCRUM-204: first slice of the owning sumak_notification database (docs/10_Datos/notification-svc.md).
-- Applied migrations are never edited; recovery is roll-forward only.
-- Delivered here: notification_template, notification_inbox, idempotency_record. Deferred to
-- follow-up tickets: notification_preference, notification_destination, notification_delivery,
-- outbox_event, inbox_event (Kafka consumers); see the service README.

CREATE TABLE notification_template (
    id UUID PRIMARY KEY,
    code VARCHAR(45) NOT NULL,
    channel VARCHAR(16) NOT NULL,
    language VARCHAR(8) NOT NULL,
    version INTEGER NOT NULL,
    title VARCHAR(160) NOT NULL,
    body TEXT NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_notification_template UNIQUE (code, channel, language, version),
    CONSTRAINT ck_notification_template_channel CHECK (channel IN ('IN_APP', 'FCM', 'TELEGRAM')),
    CONSTRAINT ck_notification_template_version CHECK (version >= 1)
);

CREATE INDEX ix_notification_template_lookup
    ON notification_template (code, channel, language, active, version DESC);

-- payload_redacted holds only the allowed template variables (no PII by contract).
-- expires_at stays NULL until a retention period is approved.
CREATE TABLE notification_inbox (
    id UUID PRIMARY KEY,
    recipient_ref UUID NOT NULL,
    event_ref UUID NOT NULL,
    template_id UUID REFERENCES notification_template (id),
    message_type VARCHAR(45) NOT NULL,
    payload_redacted JSONB NOT NULL,
    read_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_notification_inbox_event UNIQUE (recipient_ref, event_ref, message_type)
);

CREATE INDEX ix_notification_inbox_recipient
    ON notification_inbox (recipient_ref, created_at DESC, id DESC);
CREATE INDEX ix_notification_inbox_unread
    ON notification_inbox (recipient_ref, read_at, created_at DESC);

-- Command deduplication. No response body is stored: only the request digest and the own resource.
CREATE TABLE idempotency_record (
    scope_key VARCHAR(160) NOT NULL,
    operation VARCHAR(80) NOT NULL,
    command_id UUID NOT NULL,
    request_digest CHAR(64) NOT NULL,
    resource_ref UUID,
    status VARCHAR(16) NOT NULL DEFAULT 'COMPLETED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ,
    PRIMARY KEY (scope_key, operation, command_id)
);

CREATE INDEX ix_idempotency_record_expires ON idempotency_record (expires_at);
