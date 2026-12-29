package ec.gob.sumak.ballot.domain;

/**
 * Life cycle of an installed snapshot. Only READY exists in slice 1; OPEN and SEALED come later.
 */
public enum SnapshotState {
  READY
}
