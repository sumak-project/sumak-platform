package ec.gob.sumak.notification.adapter.in.kafka;

/**
 * Port of the consumer adapter for quarantining a record. Throws when the broker did not confirm.
 */
interface DeadLetterPublisher {
  void publish(DeadLetter deadLetter) throws DeadLetterException;

  /** The quarantine was not confirmed: the record must stay uncommitted and be retried later. */
  final class DeadLetterException extends Exception {
    private static final long serialVersionUID = 1L;

    DeadLetterException(Throwable cause) {
      super("dead-letter publication was not acknowledged", cause);
    }
  }
}
