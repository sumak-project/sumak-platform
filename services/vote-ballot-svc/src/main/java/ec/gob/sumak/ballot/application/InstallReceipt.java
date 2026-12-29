package ec.gob.sumak.ballot.application;

import ec.gob.sumak.ballot.domain.SnapshotState;

/** Outcome of an install: accepted (new or identical) with the stored hash and state. */
public record InstallReceipt(boolean accepted, String snapshotHash, SnapshotState state) {}
