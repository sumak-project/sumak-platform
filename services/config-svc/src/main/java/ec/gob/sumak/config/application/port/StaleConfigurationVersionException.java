package ec.gob.sumak.config.application.port;

public final class StaleConfigurationVersionException extends RuntimeException {
  public StaleConfigurationVersionException(
      String ruleKey, long expectedVersion, long actualVersion) {
    super(
        "stale configuration version for "
            + ruleKey
            + ": expected "
            + expectedVersion
            + " but was "
            + actualVersion);
  }
}
