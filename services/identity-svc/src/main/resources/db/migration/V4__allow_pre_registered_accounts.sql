-- Pre-registered staff: an account that exists before its first login and so has no OIDC subject yet.
-- Applied migrations are never edited; recovery is roll-forward only.

ALTER TABLE identity_account
    ALTER COLUMN issuer DROP NOT NULL,
    ALTER COLUMN subject DROP NOT NULL;

ALTER TABLE identity_account
    DROP CONSTRAINT IF EXISTS identity_account_status_check;

ALTER TABLE identity_account
    ADD CONSTRAINT ck_identity_account_status
        CHECK (status IN ('PRE_REGISTERED', 'PENDING', 'ACTIVE', 'SUSPENDED')),
    ADD CONSTRAINT ck_identity_account_subject_required
        CHECK (status = 'PRE_REGISTERED' OR (issuer IS NOT NULL AND subject IS NOT NULL));
