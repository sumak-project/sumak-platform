package ec.gob.sumak.citizen.application;

/** Result of applying an IdentityLinked event. */
public enum ApplyOutcome {
  /** Effect applied and event recorded in the inbox. */
  APPLIED,
  /** Same eventId and digest seen before: no second effect. */
  DUPLICATE,
  /** Staff accounts have no citizen profile; the event is recorded and has no effect. */
  IGNORED_CHANNEL,
  /** A version is missing: nothing is recorded, the watermark does not move. */
  VERSION_GAP
}
