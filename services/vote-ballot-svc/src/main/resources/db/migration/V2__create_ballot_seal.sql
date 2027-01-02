-- Slice 2 of the urna database sumak_vote_ballot: the anonymous ballot store (structure only, no
-- acceptance yet) and the final seal of a process, with the local lock that makes sealing final.
-- Applied migrations are never edited; recovery is roll-forward only.
-- No column records who or when (no created_at, actor, citizen, token or IP): the urna keeps nothing
-- that could identify or order a voter. SHA-256 columns are VARCHAR(64) with a length check.

CREATE TABLE anonymous_ballot (
    id UUID PRIMARY KEY,
    process_id UUID NOT NULL REFERENCES ballot_process_snapshot (process_id),
    ballot_version SMALLINT NOT NULL DEFAULT 1,
    ballot_digest BYTEA NOT NULL,
    CONSTRAINT uq_anonymous_ballot_process_id UNIQUE (process_id, id),
    CONSTRAINT ck_anonymous_ballot_version CHECK (ballot_version > 0)
);

-- One final seal per process (UQ process_id). The signature stays empty until the signature protocol
-- is reviewed (no homemade crypto), so it is NOT NULL but may be zero length.
CREATE TABLE ballot_seal (
    process_id UUID NOT NULL REFERENCES ballot_process_snapshot (process_id),
    seal_version INTEGER NOT NULL,
    manifest_hash VARCHAR(64) NOT NULL,
    ballot_count BIGINT NOT NULL,
    signature BYTEA NOT NULL,
    sealed_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (process_id, seal_version),
    CONSTRAINT uq_ballot_seal_process UNIQUE (process_id),
    CONSTRAINT ck_ballot_seal_version CHECK (seal_version > 0),
    CONSTRAINT ck_ballot_seal_hash CHECK (char_length(manifest_hash) = 64),
    CONSTRAINT ck_ballot_seal_count CHECK (ballot_count >= 0)
);

-- Local lock, part 1: a sealed process never changes state or sealed version again (no reopen).
CREATE FUNCTION ballot_process_snapshot_keep_sealed() RETURNS trigger AS $$
BEGIN
    IF OLD.state = 'SEALED' THEN
        RAISE EXCEPTION 'ballot set is sealed' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_ballot_process_snapshot_keep_sealed
    BEFORE UPDATE ON ballot_process_snapshot
    FOR EACH ROW EXECUTE FUNCTION ballot_process_snapshot_keep_sealed();

-- Local lock, part 2: a sealed process accepts no new ballot. FOR SHARE waits for a sealer holding
-- the row FOR UPDATE and then reads the committed state.
CREATE FUNCTION anonymous_ballot_reject_when_sealed() RETURNS trigger AS $$
DECLARE
    process_state VARCHAR(16);
BEGIN
    SELECT state INTO process_state
    FROM ballot_process_snapshot WHERE process_id = NEW.process_id FOR SHARE;
    IF process_state = 'SEALED' THEN
        RAISE EXCEPTION 'ballot set is sealed' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_anonymous_ballot_reject_when_sealed
    BEFORE INSERT ON anonymous_ballot
    FOR EACH ROW EXECUTE FUNCTION anonymous_ballot_reject_when_sealed();
