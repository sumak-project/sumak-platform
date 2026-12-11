package ec.gob.sumak.config.application.port;

public final class DuplicateParameterKeyException extends RuntimeException {
  public DuplicateParameterKeyException(String key) {
    super("configuration parameter key already exists: " + key);
  }
}
