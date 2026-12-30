-- SCRUM-408: the digest of the snapshot the urna accepted when the process was opened (docs/10_Datos/vote-eligibility-svc.md,
-- snapshot_hash char(64), nullable). Applied migrations are never edited; recovery is roll-forward only.
-- Scoped decision: the documented READY state is not modelled; a process goes DRAFT -> OPEN directly after the urna
-- accepts the snapshot, so any non-DRAFT process must carry its hash. No voter data, no cross-service reference.

ALTER TABLE vote_process
    ADD COLUMN snapshot_hash CHAR(64),
    ADD CONSTRAINT ck_vote_process_snapshot_hash_format
        CHECK (snapshot_hash IS NULL OR snapshot_hash ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_vote_process_snapshot_hash_when_opened
        CHECK (status = 'DRAFT' OR snapshot_hash IS NOT NULL);
