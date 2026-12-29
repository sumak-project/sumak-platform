-- SCRUM-383: forward-only. Lease/claim columns for the import worker and key custody columns for records.
-- registry_record has no rows yet (no import adapter exists), so the new key columns stay NULLABLE:
-- they are filled by the envelope cipher slice and tightened by a later migration when every row has them.
-- Lease columns only live while a batch is RECEIVED; attempts counts claims. reject_reason holds a short code, never row data.

ALTER TABLE registry_record
    ADD COLUMN key_id VARCHAR(80),
    ADD COLUMN cipher_version SMALLINT,
    ADD CONSTRAINT ck_registry_record_cipher_version CHECK (cipher_version IS NULL OR cipher_version > 0),
    ADD CONSTRAINT ck_registry_record_key_pair CHECK ((key_id IS NULL) = (cipher_version IS NULL));

ALTER TABLE registry_import_batch
    ADD COLUMN claimed_by VARCHAR(80),
    ADD COLUMN lease_until TIMESTAMPTZ,
    ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN reject_reason VARCHAR(40),
    ADD CONSTRAINT ck_registry_import_batch_attempts CHECK (attempts >= 0),
    ADD CONSTRAINT ck_registry_import_batch_lease_pair CHECK ((claimed_by IS NULL) = (lease_until IS NULL)),
    ADD CONSTRAINT ck_registry_import_batch_lease_status CHECK (claimed_by IS NULL OR status = 'RECEIVED'),
    ADD CONSTRAINT ck_registry_import_batch_reject_reason CHECK (reject_reason IS NULL OR status = 'REJECTED');

CREATE INDEX ix_registry_import_batch_claim ON registry_import_batch (status, lease_until);
