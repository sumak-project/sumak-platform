-- SCRUM-203: first slice of the owning sumak_citizen database (docs/10_Datos/citizen-profile-svc.md).
-- Applied migrations are never edited; recovery is roll-forward only.

-- citizen_profile: dictionary columns for this slice only. registry_ref, display_name and
-- parish_ref are NOT NULL in the dictionary but IdentityLinked does not carry them; they are
-- filled by CompleteProfile (follow-up), so they are nullable here. No cedula is stored.
CREATE TABLE citizen_profile (
    id UUID PRIMARY KEY,
    account_ref UUID NOT NULL,
    registry_ref UUID,
    display_name VARCHAR(160),
    parish_ref UUID,
    language VARCHAR(8) NOT NULL DEFAULT 'es',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    -- Watermark: highest IdentityLinked aggregate version applied for this account.
    identity_version BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_citizen_profile_account_ref UNIQUE (account_ref),
    CONSTRAINT uq_citizen_profile_registry_ref UNIQUE (registry_ref),
    CONSTRAINT ck_citizen_profile_status CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED')),
    CONSTRAINT ck_citizen_profile_identity_version CHECK (identity_version >= 1)
);

-- Technical inbox (docs/11_Contratos/01, "Por cada evento"): the event and its effect commit in
-- the same transaction. The dictionary has no inbox table; proposed addition, pending docs update.
CREATE TABLE processed_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(64) NOT NULL,
    digest CHAR(64) NOT NULL,
    account_ref UUID NOT NULL,
    aggregate_version BIGINT NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_processed_event_version CHECK (aggregate_version >= 1)
);

CREATE INDEX ix_processed_event_account_ref ON processed_event (account_ref, aggregate_version);
