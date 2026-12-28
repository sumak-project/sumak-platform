package ec.gob.sumak.media.domain;

/** Life of an upload intent: ISSUED, then CONFIRMED, EXPIRED or ABORTED. */
public enum IntentStatus {
  ISSUED,
  CONFIRMED,
  EXPIRED,
  ABORTED
}
