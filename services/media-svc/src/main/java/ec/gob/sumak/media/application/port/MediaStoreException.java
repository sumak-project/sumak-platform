package ec.gob.sumak.media.application.port;

/** The store cannot answer. The message carries no SQL text or values. */
public class MediaStoreException extends RuntimeException {
  public MediaStoreException(Throwable cause) {
    super("media store unavailable", cause);
  }
}
