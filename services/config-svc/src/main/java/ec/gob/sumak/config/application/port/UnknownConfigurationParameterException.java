package ec.gob.sumak.config.application.port;

public final class UnknownConfigurationParameterException extends RuntimeException {
  public UnknownConfigurationParameterException(String key) {
    super("unknown configuration parameter: " + key);
  }
}
