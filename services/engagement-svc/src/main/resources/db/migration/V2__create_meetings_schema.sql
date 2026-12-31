-- SCRUM-443: write model of the sumak_engagement database, slice 2 (meetings and actas). ADR-0026.
-- Applied migrations are never edited; recovery is roll-forward only.
-- Spanish (*_es) is required; Kichwa (*_ki) is optional and falls back to Spanish in the clients.
-- The acta (minutes) belongs to its meeting: ordered text blocks plus an optional media-svc file reference
-- (acta_media_file_id; no foreign key reaches another service database).
-- Attendance stores only an opaque account reference per meeting, never a name, document or location.

CREATE TABLE meeting (
    id UUID PRIMARY KEY,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    published_at TIMESTAMPTZ,
    scheduled_at TIMESTAMPTZ NOT NULL,
    tag_es VARCHAR(60) NOT NULL,
    tag_ki VARCHAR(60),
    title_es VARCHAR(220) NOT NULL,
    title_ki VARCHAR(220),
    location_es VARCHAR(200) NOT NULL,
    location_ki VARCHAR(200),
    urgent BOOLEAN NOT NULL DEFAULT FALSE,
    attendance_count INTEGER NOT NULL DEFAULT 0,
    acta_media_file_id UUID,
    acta_published_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT ck_meeting_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'CANCELLED')),
    CONSTRAINT ck_meeting_published CHECK (status <> 'PUBLISHED' OR published_at IS NOT NULL),
    CONSTRAINT ck_meeting_acta_published CHECK (acta_published_at IS NULL OR published_at IS NOT NULL),
    CONSTRAINT ck_meeting_title CHECK (char_length(btrim(title_es)) > 0),
    CONSTRAINT ck_meeting_attendance_count CHECK (attendance_count >= 0),
    CONSTRAINT ck_meeting_row_version CHECK (row_version > 0)
);

CREATE INDEX ix_meeting_status_scheduled ON meeting (status, scheduled_at);

CREATE TABLE meeting_acta_block (
    id UUID PRIMARY KEY,
    meeting_id UUID NOT NULL REFERENCES meeting (id) ON DELETE CASCADE,
    position INTEGER NOT NULL,
    kind VARCHAR(16) NOT NULL,
    text_es VARCHAR(4000) NOT NULL,
    text_ki VARCHAR(4000),
    CONSTRAINT uq_meeting_acta_block_position UNIQUE (meeting_id, position),
    CONSTRAINT ck_meeting_acta_block_kind CHECK (kind IN ('PARAGRAPH', 'QUOTE', 'HEADING', 'BULLET')),
    CONSTRAINT ck_meeting_acta_block_position CHECK (position >= 0),
    CONSTRAINT ck_meeting_acta_block_text CHECK (char_length(btrim(text_es)) > 0)
);

CREATE TABLE meeting_attendance (
    meeting_id UUID NOT NULL REFERENCES meeting (id) ON DELETE CASCADE,
    attendee_ref UUID NOT NULL,
    confirmed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (meeting_id, attendee_ref)
);

CREATE INDEX ix_meeting_attendance_attendee ON meeting_attendance (attendee_ref);
