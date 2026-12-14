-- SCRUM-221 slice 2: append-only consent history (docs/10_Datos/citizen-profile-svc.md,
-- citizen_consent). One row per decision (grant or revocation) per purpose and policy version;
-- the latest decision by decided_at is the current one. Rows are never updated or deleted.
-- Applied migrations are never edited; recovery is roll-forward only.
CREATE TABLE citizen_consent (
    id UUID PRIMARY KEY,
    citizen_id UUID NOT NULL,
    purpose VARCHAR(48) NOT NULL,
    policy_version VARCHAR(32) NOT NULL,
    granted BOOLEAN NOT NULL,
    decided_at TIMESTAMPTZ NOT NULL,
    channel VARCHAR(16) NOT NULL,
    CONSTRAINT fk_citizen_consent_citizen FOREIGN KEY (citizen_id) REFERENCES citizen_profile (id),
    CONSTRAINT uq_citizen_consent_decision UNIQUE (citizen_id, purpose, policy_version, decided_at)
);

CREATE INDEX ix_citizen_consent_latest ON citizen_consent (citizen_id, purpose, decided_at DESC);
