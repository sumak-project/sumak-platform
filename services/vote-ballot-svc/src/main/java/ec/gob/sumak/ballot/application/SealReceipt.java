package ec.gob.sumak.ballot.application;

import ec.gob.sumak.ballot.domain.SnapshotState;

/** Outcome of a seal: version, manifest hash and ballot count of the sealed set. */
public record SealReceipt(int sealVersion, String manifestHash, long count, SnapshotState state) {}
