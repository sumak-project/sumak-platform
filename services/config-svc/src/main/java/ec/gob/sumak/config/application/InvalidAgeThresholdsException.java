package ec.gob.sumak.config.application;

/** The revision in force cannot be read as an age rule set. */
public final class InvalidAgeThresholdsException extends RuntimeException {
  public InvalidAgeThresholdsException(long ruleVersion, String reason) {
    super("invalid age thresholds at version " + ruleVersion + ": " + reason);
  }
}
