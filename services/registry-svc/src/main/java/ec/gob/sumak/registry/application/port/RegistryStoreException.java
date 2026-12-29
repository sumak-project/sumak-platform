package ec.gob.sumak.registry.application.port;

/** The registry database failed. The cause never reaches a caller. */
public class RegistryStoreException extends RuntimeException {
  public RegistryStoreException(Throwable cause) {
    super("registry store failure", cause);
  }
}
