package ec.gob.sumak.config.application.port;

/**
 * The parameter no longer has the expected version, so nothing was written. This is a concurrency
 * conflict (gRPC {@code ABORTED}): the caller must read the current version and decide again, never
 * retry the same command blindly.
 */
public final class StaleConfigurationVersionException extends RuntimeException {
  private final String ruleKey;
  private final long expectedVersion;
  private final long actualVersion;

  public StaleConfigurationVersionException(
      String ruleKey, long expectedVersion, long actualVersion) {
    super(
        "stale configuration version for "
            + ruleKey
            + ": expected "
            + expectedVersion
            + " but was "
            + actualVersion);
    this.ruleKey = ruleKey;
    this.expectedVersion = expectedVersion;
    this.actualVersion = actualVersion;
  }

  public String ruleKey() {
    return ruleKey;
  }

  public long expectedVersion() {
    return expectedVersion;
  }

  public long actualVersion() {
    return actualVersion;
  }
}
