package ec.gob.sumak.notification.adapter.in.kafka;

/** The record does not follow the event envelope: a permanent error that is never retried. */
final class MalformedEventException extends Exception {
  private static final long serialVersionUID = 1L;

  MalformedEventException(String reason) {
    super(reason, null, false, false);
  }
}
