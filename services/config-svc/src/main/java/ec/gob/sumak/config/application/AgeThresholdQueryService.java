package ec.gob.sumak.config.application;

import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ParameterValue;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The query behind {@code AgeThresholds}, built on the effective-date selection. */
public final class AgeThresholdQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(AgeThresholdQueryService.class);
  public static final String RULE_CODE = "AGE_THRESHOLDS";
  public static final String REGISTRATION_AGE = "registrationAge";
  public static final String VOTE_AGE = "voteAge";
  public static final String INCIDENT_AGE = "incidentAge";

  private final ConfigurationQueryService configuration;
  private final Clock clock;

  public AgeThresholdQueryService(ConfigurationQueryService configuration, Clock clock) {
    this.configuration = Objects.requireNonNull(configuration, "configuration");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /**
   * The age thresholds in force at {@code asOf}.
   *
   * @param asOf instant of interest; null means now
   * @throws AgeThresholdsUnavailableException if no revision is in force
   * @throws InvalidAgeThresholdsException if the revision in force lacks a usable age
   */
  public AgeThresholds ageThresholds(Instant asOf) {
    var instant = asOf == null ? clock.instant() : asOf;
    var revision =
        configuration
            .effectiveRule(RULE_CODE, instant)
            .orElseThrow(() -> new AgeThresholdsUnavailableException(instant));
    var thresholds =
        new AgeThresholds(
            age(revision, REGISTRATION_AGE),
            age(revision, VOTE_AGE),
            age(revision, INCIDENT_AGE),
            revision.version());
    LOG.atDebug()
        .addKeyValue("operation", "read_age_thresholds")
        .log("age thresholds read at rule version {}", revision.version());
    return thresholds;
  }

  private static int age(ConfigurationRuleRevision revision, String name) {
    if (!(revision.value() instanceof ParameterValue.IntegerSetValue set)) {
      throw new InvalidAgeThresholdsException(revision.version(), "value is not an integer set");
    }
    Long age = set.values().get(name);
    if (age == null || age < 0 || age > Integer.MAX_VALUE) {
      throw new InvalidAgeThresholdsException(revision.version(), name + " is missing or invalid");
    }
    return age.intValue();
  }
}
