package ec.gob.sumak.config.application;

import static ec.gob.sumak.config.application.AgeThresholdQueryService.INCIDENT_AGE;
import static ec.gob.sumak.config.application.AgeThresholdQueryService.REGISTRATION_AGE;
import static ec.gob.sumak.config.application.AgeThresholdQueryService.RULE_CODE;
import static ec.gob.sumak.config.application.AgeThresholdQueryService.VOTE_AGE;

import ec.gob.sumak.config.application.AgeThresholdUpdateRejectedException.Reason;
import ec.gob.sumak.config.application.port.ConfigurationHistory;
import ec.gob.sumak.config.application.port.ConfigurationParameterRepository;
import ec.gob.sumak.config.application.port.DuplicateParameterKeyException;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The use case behind {@code UpdateAgeThresholds}. The caller must already be authorized. A change
 * is a new revision of {@code AGE_THRESHOLDS}: it applies from its effective date, which may not be
 * in the past, and never rewrites a stored value.
 */
public final class UpdateAgeThresholdsService {
  private static final Logger LOG = LoggerFactory.getLogger(UpdateAgeThresholdsService.class);
  private static final String OPERATION = "update_age_thresholds";
  private static final List<String> AGES = List.of(REGISTRATION_AGE, VOTE_AGE, INCIDENT_AGE);

  private final ConfigurationParameterRepository parameters;
  private final ConfigurationHistory history;
  private final PublishConfigurationRuleService publication;
  private final AgeBounds bounds;
  private final Clock clock;

  /**
   * @param bounds accepted ages; null refuses every new change
   */
  public UpdateAgeThresholdsService(
      ConfigurationParameterRepository parameters,
      ConfigurationHistory history,
      PublishConfigurationRuleService publication,
      AgeBounds bounds,
      Clock clock) {
    this.parameters = Objects.requireNonNull(parameters, "parameters");
    this.history = Objects.requireNonNull(history, "history");
    this.publication = Objects.requireNonNull(publication, "publication");
    this.bounds = bounds;
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public ConfigurationRuleRevision update(UpdateAgeThresholdsCommand command) {
    long started = System.nanoTime();
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("age thresholds update started: expected version {}", command.expectedVersion());
    try {
      var revision = apply(command);
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
          .log("age thresholds update finished: rule version {}", revision.version());
      return revision;
    } catch (AgeThresholdUpdateRejectedException rejected) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", rejected.reason().name())
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
          .log("age thresholds update rejected");
      throw rejected;
    }
  }

  private ConfigurationRuleRevision apply(UpdateAgeThresholdsCommand command) {
    var publish =
        new PublishConfigurationRuleCommand(
            command.commandId(),
            command.actorRef(),
            UUID.randomUUID(),
            RULE_CODE,
            command.expectedVersion(),
            merged(command),
            command.effectiveFrom());
    // A repeated command keeps its first result even after its effective date has passed.
    var replayed = history.replay(publish);
    if (replayed.isPresent()) {
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .log("repeated command answered with its first result");
      return replayed.get();
    }
    validate((ParameterValue.IntegerSetValue) publish.value(), publish);
    if (command.expectedVersion() == 0) {
      registerParameter();
    }
    return publication.publish(publish);
  }

  /**
   * The requested ages over those of the expected version. That revision is immutable, so a retry
   * builds the same value.
   */
  private ParameterValue.IntegerSetValue merged(UpdateAgeThresholdsCommand command) {
    Map<String, Long> values = new LinkedHashMap<>();
    if (command.expectedVersion() > 0) {
      var revisions = history.history(RULE_CODE);
      var base =
          revisions.stream()
              .filter(revision -> revision.version() == command.expectedVersion())
              .findFirst()
              .orElseThrow(
                  () ->
                      new StaleConfigurationVersionException(
                          RULE_CODE,
                          command.expectedVersion(),
                          revisions.isEmpty() ? 0 : revisions.getLast().version()));
      if (!(base.value() instanceof ParameterValue.IntegerSetValue set)) {
        throw new InvalidAgeThresholdsException(base.version(), "value is not an integer set");
      }
      values.putAll(set.values());
    }
    put(values, REGISTRATION_AGE, command.registrationAge());
    put(values, VOTE_AGE, command.voteAge());
    put(values, INCIDENT_AGE, command.incidentAge());
    if (!values.keySet().containsAll(AGES)) {
      throw new AgeThresholdUpdateRejectedException(Reason.INCOMPLETE_FIRST_PUBLICATION);
    }
    return new ParameterValue.IntegerSetValue(values);
  }

  private void validate(
      ParameterValue.IntegerSetValue value, PublishConfigurationRuleCommand command) {
    if (bounds == null) {
      throw new AgeThresholdUpdateRejectedException(Reason.BOUNDS_NOT_CONFIGURED);
    }
    if (!AGES.stream().allMatch(name -> bounds.contains(value.values().get(name)))) {
      throw new AgeThresholdUpdateRejectedException(Reason.AGE_OUT_OF_BOUNDS);
    }
    if (command.effectiveFrom().isBefore(clock.instant())) {
      throw new AgeThresholdUpdateRejectedException(Reason.EFFECTIVE_FROM_IN_PAST);
    }
  }

  /** The first publication creates the parameter; concurrent first publishers share it. */
  private void registerParameter() {
    if (parameters.findByKey(RULE_CODE).isPresent()) {
      return;
    }
    try {
      parameters.register(
          new ConfigurationParameter(
              UUID.nameUUIDFromBytes(RULE_CODE.getBytes(StandardCharsets.UTF_8)),
              RULE_CODE,
              "Minimum ages for registration, voting and incident reporting",
              ParameterValueType.INTEGER_SET,
              true));
    } catch (DuplicateParameterKeyException registeredMeanwhile) {
      // Publication verifies the expected version under the parameter row lock.
    }
  }

  private static void put(Map<String, Long> values, String name, Integer age) {
    if (age != null) {
      values.put(name, age.longValue());
    }
  }
}
