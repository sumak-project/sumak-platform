package ec.gob.sumak.config.application;

/**
 * Minimum ages for registration, voting and incident reporting, published together under one
 * version. The survey threshold is deferred ({@code RF-CFG-04}).
 */
public record AgeThresholds(int registrationAge, int voteAge, int incidentAge, long ruleVersion) {

  public AgeThresholds {
    if (registrationAge < 0 || voteAge < 0 || incidentAge < 0) {
      throw new IllegalArgumentException("ages must not be negative");
    }
    if (ruleVersion < 1) {
      throw new IllegalArgumentException("ruleVersion must be positive");
    }
  }
}
