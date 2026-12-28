package ec.gob.sumak.media.application.port;

/** The object store cannot answer. The message carries no endpoint or target. */
public class StorageUnavailableException extends RuntimeException {
  public StorageUnavailableException() {
    super("object storage unavailable");
  }
}
