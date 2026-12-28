package ec.gob.sumak.media.application;

/** The intent is expired, confirmed or aborted. */
public class IntentNotActiveException extends RuntimeException {
  public IntentNotActiveException() {
    super("upload intent is not active");
  }
}
