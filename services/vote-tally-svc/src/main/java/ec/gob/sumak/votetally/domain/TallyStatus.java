package ec.gob.sumak.votetally.domain;

/** Life cycle of a tally run: PENDING, RUNNING, VERIFIED, PUBLISHED, or FAILED from RUNNING. */
public enum TallyStatus {
  PENDING,
  RUNNING,
  VERIFIED,
  FAILED,
  PUBLISHED
}
