-- SCRUM-380: minimal eligibility-check results (docs/10_Datos/registry-svc.md, registry_validation).
-- Applied migrations are never edited; recovery is roll-forward only.
-- Append-only: rows are never updated or deleted. No foreign key reaches another service database;
-- rule_ref is the external config-svc rule version and is validated by the caller contract.

CREATE TABLE registry_validation (
    id UUID PRIMARY KEY,
    registry_id UUID REFERENCES registry_record (id),
    request_key UUID NOT NULL,
    purpose VARCHAR(24) NOT NULL,
    rule_ref UUID NOT NULL,
    decision VARCHAR(16) NOT NULL,
    proof_ref VARCHAR(160),
    checked_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ,
    CONSTRAINT uq_registry_validation_request_key UNIQUE (request_key),
    CONSTRAINT ck_registry_validation_purpose CHECK (purpose IN ('REGISTRATION', 'VOTE', 'INCIDENT')),
    CONSTRAINT ck_registry_validation_decision CHECK (decision IN ('ALLOW', 'DENY', 'PENDING')),
    CONSTRAINT ck_registry_validation_allow CHECK (
        decision <> 'ALLOW' OR (registry_id IS NOT NULL AND expires_at IS NOT NULL)),
    CONSTRAINT ck_registry_validation_expiry CHECK (expires_at IS NULL OR expires_at > checked_at),
    CONSTRAINT ck_registry_validation_proof CHECK (proof_ref IS NULL OR char_length(btrim(proof_ref)) > 0)
);

CREATE INDEX ix_registry_validation_registry
    ON registry_validation (registry_id, purpose, checked_at DESC);

CREATE FUNCTION registry_validation_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'registry_validation is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_registry_validation_append_only
    BEFORE UPDATE OR DELETE ON registry_validation
    FOR EACH ROW EXECUTE FUNCTION registry_validation_append_only();
