package ec.gob.sumak.citizen.adapter.in.kafka;

/**
 * The record does not follow the IdentityLinked envelope: a permanent error that is never retried.
 */
final class MalformedEventException extends Exception {
  private static final long serialVersionUID = 1L;

  MalformedEventException(String reason) {
    super(reason, null, false, false);
  }
}
