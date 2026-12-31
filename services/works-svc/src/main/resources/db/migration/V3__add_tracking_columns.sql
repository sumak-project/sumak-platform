-- SCRUM-437: project-tracking attributes entered by administrators and read by citizens.
-- Roll-forward only. Existing rows keep valid defaults. remaining amount is derived, not stored.

ALTER TABLE public_work
    ADD COLUMN title_ki VARCHAR(240),
    ADD COLUMN description_ki TEXT,
    ADD COLUMN sector_name VARCHAR(160) NOT NULL DEFAULT '',
    ADD COLUMN sector_name_ki VARCHAR(160),
    ADD COLUMN category_name VARCHAR(160) NOT NULL DEFAULT '',
    ADD COLUMN category_name_ki VARCHAR(160),
    ADD COLUMN supervisor_name VARCHAR(160) NOT NULL DEFAULT '',
    ADD COLUMN phase SMALLINT NOT NULL DEFAULT 0,
    ADD COLUMN carryover BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE public_work
    ADD CONSTRAINT ck_public_work_phase CHECK (phase BETWEEN 0 AND 2);
