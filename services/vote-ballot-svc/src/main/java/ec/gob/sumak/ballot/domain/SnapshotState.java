package ec.gob.sumak.ballot.domain;

/**
 * Life cycle of an installed snapshot: READY, OPEN (ballot acceptance, a later slice) and SEALED.
 * SEALED is final: there is no way back.
 */
public enum SnapshotState {
  READY,
  OPEN,
  SEALED
}
