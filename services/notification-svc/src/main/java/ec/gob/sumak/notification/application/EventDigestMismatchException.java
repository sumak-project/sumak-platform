package ec.gob.sumak.notification.application;

/**
 * An event id that was already processed arrived again with different content. It is never applied:
 * the consumer quarantines the record. Carries no event data.
 */
public final class EventDigestMismatchException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public EventDigestMismatchException() {
    super("event id reused with a different payload digest");
  }
}
