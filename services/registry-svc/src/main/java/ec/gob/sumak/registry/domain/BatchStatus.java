package ec.gob.sumak.registry.domain;

/** Life cycle of an import batch: RECEIVED -> VALIDATED -> ACTIVE or REJECTED. */
public enum BatchStatus {
  RECEIVED,
  VALIDATED,
  ACTIVE,
  REJECTED
}
