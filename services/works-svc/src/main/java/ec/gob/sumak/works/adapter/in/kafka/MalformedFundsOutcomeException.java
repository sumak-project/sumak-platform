package ec.gob.sumak.works.adapter.in.kafka;

/** The record is not a valid funds answer; the message names a field and never echoes content. */
final class MalformedFundsOutcomeException extends Exception {
  private static final long serialVersionUID = 1L;

  MalformedFundsOutcomeException(String message) {
    super(message);
  }
}
