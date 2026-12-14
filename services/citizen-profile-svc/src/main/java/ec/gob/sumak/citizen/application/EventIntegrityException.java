package ec.gob.sumak.citizen.application;

/** The same eventId arrived with a different digest: never applied, never retried. */
public final class EventIntegrityException extends RuntimeException {
  public EventIntegrityException() {
    super("event id was already seen with different content");
  }
}
