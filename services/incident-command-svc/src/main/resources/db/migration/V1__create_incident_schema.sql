-- SCRUM-336: first slice of sumak_incident_write (docs/10_Datos/incident-command-svc.md, ADR-0022).
-- Applied migrations are never edited; recovery is roll-forward only.
-- Deferred: maintenance_crew, incident_assignment, incident_media_link,
-- incident_duplicate_candidate, incident_repair_request.
-- postgis needs a superuser: the database bootstrap creates it, this statement is then a no-op.
CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE incident (
    id UUID PRIMARY KEY,
    reporter_ref UUID NOT NULL,
    work_ref UUID,
    category VARCHAR(40) NOT NULL,
    summary VARCHAR(240) NOT NULL,
    description TEXT NOT NULL,
    geom geometry(Point, 4326) NOT NULL,
    accuracy_m NUMERIC(8, 2),
    parish_ref UUID,
    status VARCHAR(24) NOT NULL DEFAULT 'VALIDATING',
    reason_code VARCHAR(40),
    client_operation_id UUID NOT NULL,
    request_digest CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_incident_client_operation UNIQUE (reporter_ref, client_operation_id),
    CONSTRAINT ck_incident_accuracy CHECK (accuracy_m >= 0),
    CONSTRAINT ck_incident_geom CHECK (ST_IsValid(geom)),
    CONSTRAINT ck_incident_status CHECK (
        status IN ('VALIDATING', 'PENDING', 'IN_REVIEW', 'ASSIGNED', 'RESOLVED', 'REJECTED'))
);

CREATE INDEX ix_incident_reporter ON incident (reporter_ref, created_at DESC, id DESC);
CREATE INDEX ix_incident_status_parish ON incident (status, parish_ref, created_at);
CREATE INDEX ix_incident_geom ON incident USING gist (geom);

-- Append-only transition audit.
CREATE TABLE incident_status_history (
    id UUID PRIMARY KEY,
    incident_id UUID NOT NULL REFERENCES incident (id),
    from_status VARCHAR(24),
    to_status VARCHAR(24) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    actor_ref UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_incident_history ON incident_status_history (incident_id, occurred_at DESC, id);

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

-- IncidentReported payloads carry the GPS point: the relay deletes those rows once acknowledged.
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
    CONSTRAINT ck_outbox_event_attempts CHECK (attempts >= 0)
);

CREATE INDEX ix_outbox_event_dispatch ON outbox_event (state, next_attempt_at, occurred_at);

CREATE TABLE inbox_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(100) NOT NULL,
    payload_digest CHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL
);
