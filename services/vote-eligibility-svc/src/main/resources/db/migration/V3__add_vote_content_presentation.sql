-- SCRUM-438: presentation content of a vote process, entered by administrators and shown by the citizen app
-- (docs/10_Datos/vote-eligibility-svc.md). Applied migrations are never edited; recovery is roll-forward only.
-- Texts are Spanish (es) with an optional Kichwa (ki) translation. The content belongs to this service: no
-- cross-service join and no foreign key to another owner. No voter data is stored.

ALTER TABLE vote_process
    ADD COLUMN title_ki VARCHAR(220),
    ADD COLUMN description_es TEXT,
    ADD COLUMN description_ki TEXT,
    ADD CONSTRAINT ck_vote_process_title_ki CHECK (title_ki IS NULL OR char_length(btrim(title_ki)) > 0),
    ADD CONSTRAINT ck_vote_process_description_es CHECK (description_es IS NULL OR char_length(description_es) <= 2000),
    ADD CONSTRAINT ck_vote_process_description_ki CHECK (description_ki IS NULL OR char_length(description_ki) <= 2000);

ALTER TABLE vote_option
    ADD COLUMN position INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN label_ki VARCHAR(200),
    ADD COLUMN description_es TEXT,
    ADD COLUMN description_ki TEXT,
    ADD COLUMN icon VARCHAR(40),
    ADD COLUMN tint VARCHAR(16),
    ADD COLUMN audio_seconds INTEGER,
    ADD CONSTRAINT ck_vote_option_position CHECK (position >= 0),
    ADD CONSTRAINT ck_vote_option_label_ki CHECK (label_ki IS NULL OR char_length(btrim(label_ki)) > 0),
    ADD CONSTRAINT ck_vote_option_description_es CHECK (description_es IS NULL OR char_length(description_es) <= 2000),
    ADD CONSTRAINT ck_vote_option_description_ki CHECK (description_ki IS NULL OR char_length(description_ki) <= 2000),
    ADD CONSTRAINT ck_vote_option_icon CHECK (icon IS NULL OR icon ~ '^[a-z0-9_-]{1,40}$'),
    ADD CONSTRAINT ck_vote_option_tint
        CHECK (tint IS NULL OR tint IN ('BLUE', 'PINK', 'TEAL', 'GREEN', 'ORANGE', 'PURPLE')),
    ADD CONSTRAINT ck_vote_option_audio_seconds CHECK (audio_seconds IS NULL OR audio_seconds BETWEEN 0 AND 3600);

CREATE TABLE vote_option_project (
    id UUID PRIMARY KEY,
    option_id UUID NOT NULL REFERENCES vote_option (id),
    position INTEGER NOT NULL DEFAULT 0,
    name_es VARCHAR(200) NOT NULL,
    name_ki VARCHAR(200),
    duration_value NUMERIC(5, 1) NOT NULL,
    duration_unit VARCHAR(8) NOT NULL,
    cost_usd NUMERIC(14, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_vote_option_project_position CHECK (position >= 0),
    CONSTRAINT ck_vote_option_project_name CHECK (char_length(btrim(name_es)) > 0),
    CONSTRAINT ck_vote_option_project_name_ki CHECK (name_ki IS NULL OR char_length(btrim(name_ki)) > 0),
    CONSTRAINT ck_vote_option_project_duration CHECK (duration_value > 0),
    CONSTRAINT ck_vote_option_project_unit CHECK (duration_unit IN ('MONTHS', 'WEEKS')),
    CONSTRAINT ck_vote_option_project_cost CHECK (cost_usd >= 0)
);

CREATE INDEX ix_vote_option_project_option ON vote_option_project (option_id, position);
