package ec.gob.sumak.config.adapter.in;

import com.google.protobuf.Struct;
import com.google.protobuf.Timestamp;
import com.google.protobuf.Value;
import ec.gob.sumak.config.application.AgeThresholds;
import ec.gob.sumak.config.application.UpdateAgeThresholdsCommand;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsResponse;
import ec.gob.sumak.contracts.config.v1.ConfigurationResponse;
import ec.gob.sumak.contracts.config.v1.ConfigurationState;
import ec.gob.sumak.contracts.config.v1.GetEffectiveRuleResponse;
import ec.gob.sumak.contracts.config.v1.ParameterVersion;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Translates between contract messages and application types. A value the application cannot accept
 * raises {@link IllegalArgumentException}.
 */
final class ConfigMessageMapper {
  private static final String STATE_PREFIX = "CONFIGURATION_STATE_";
  // Range of google.protobuf.Timestamp: years 0001 to 9999.
  private static final long MIN_SECONDS = -62_135_596_800L;
  private static final long MAX_SECONDS = 253_402_300_799L;
  // Largest magnitude a double carries without gaps between integers.
  private static final long MAX_EXACT_INTEGER = 1L << 53;
  // Struct member that carries a value which is not itself a set of named members.
  private static final String SCALAR_MEMBER = "value";

  private static final Pattern UUID_FORM =
      Pattern.compile("\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}");

  private ConfigMessageMapper() {}

  static Instant instant(Timestamp source) {
    if (source.getSeconds() < MIN_SECONDS
        || source.getSeconds() > MAX_SECONDS
        || source.getNanos() < 0
        || source.getNanos() > 999_999_999) {
      throw new IllegalArgumentException("timestamp is out of range");
    }
    return Instant.ofEpochSecond(source.getSeconds(), source.getNanos());
  }

  static UpdateAgeThresholdsCommand command(UpdateAgeThresholdsRequest request, UUID actorRef) {
    if (!request.hasEffectiveFrom()) {
      throw new IllegalArgumentException("effective_from is required");
    }
    var commandId = request.getCommandId();
    if (!UUID_FORM.matcher(commandId).matches()) {
      throw new IllegalArgumentException("command_id must be a UUID");
    }
    return new UpdateAgeThresholdsCommand(
        UUID.fromString(commandId),
        actorRef,
        request.hasRegistrationAge() ? request.getRegistrationAge() : null,
        request.hasVoteAge() ? request.getVoteAge() : null,
        request.hasIncidentAge() ? request.getIncidentAge() : null,
        instant(request.getEffectiveFrom()),
        request.getExpectedVersion());
  }

  static UpdateAgeThresholdsResponse update(ConfigurationRuleRevision revision) {
    return UpdateAgeThresholdsResponse.newBuilder()
        .setVersion(revision.version())
        .setStatus(state(revision))
        .build();
  }

  static ConfigurationResponse configuration(List<ConfigurationRuleRevision> revisions) {
    return ConfigurationResponse.newBuilder()
        .addAllParameters(revisions.stream().map(ConfigMessageMapper::parameter).toList())
        .build();
  }

  static AgeThresholdsResponse ageThresholds(AgeThresholds thresholds) {
    return AgeThresholdsResponse.newBuilder()
        .setRegistrationAge(thresholds.registrationAge())
        .setVoteAge(thresholds.voteAge())
        .setIncidentAge(thresholds.incidentAge())
        .setRuleVersion(thresholds.ruleVersion())
        .build();
  }

  /** {@code rule_ref} is the revision id, which stays valid after the revision is superseded. */
  static GetEffectiveRuleResponse effectiveRule(ConfigurationRuleRevision revision) {
    var response =
        GetEffectiveRuleResponse.newBuilder()
            .setRuleRef(revision.revisionId().toString())
            .setVersion(revision.version())
            .setParameters(struct(revision.value()))
            .setEffectiveFrom(timestamp(revision.effectiveFrom()));
    if (revision.effectiveUntil() != null) {
      response.setEffectiveUntil(timestamp(revision.effectiveUntil()));
    }
    return response.build();
  }

  private static ParameterVersion parameter(ConfigurationRuleRevision revision) {
    var parameter =
        ParameterVersion.newBuilder()
            .setKey(revision.ruleKey())
            .setVersion(revision.version())
            .setValueType(revision.value().type().name())
            .setValue(revision.value().toJson())
            .setEffectiveFrom(timestamp(revision.effectiveFrom()))
            .setState(state(revision));
    if (revision.effectiveUntil() != null) {
      parameter.setEffectiveUntil(timestamp(revision.effectiveUntil()));
    }
    return parameter.build();
  }

  private static ConfigurationState state(ConfigurationRuleRevision revision) {
    return ConfigurationState.valueOf(STATE_PREFIX + revision.status().name());
  }

  private static Struct struct(ParameterValue value) {
    var struct = Struct.newBuilder();
    switch (value) {
      case ParameterValue.IntegerSetValue set ->
          set.values().forEach((name, number) -> struct.putFields(name, number(number)));
      case ParameterValue.IntegerValue integer ->
          struct.putFields(SCALAR_MEMBER, number(integer.value()));
      case ParameterValue.DecimalValue decimal ->
          struct.putFields(SCALAR_MEMBER, number(decimal.value()));
      case ParameterValue.BooleanValue bool ->
          struct.putFields(SCALAR_MEMBER, Value.newBuilder().setBoolValue(bool.value()).build());
      case ParameterValue.TextValue text ->
          struct.putFields(SCALAR_MEMBER, Value.newBuilder().setStringValue(text.value()).build());
    }
    return struct.build();
  }

  private static Value number(long number) {
    if (number < -MAX_EXACT_INTEGER || number > MAX_EXACT_INTEGER) {
      throw new UnrepresentableValueException();
    }
    return Value.newBuilder().setNumberValue(number).build();
  }

  private static Value number(BigDecimal number) {
    double approximation = number.doubleValue();
    if (!Double.isFinite(approximation)
        || BigDecimal.valueOf(approximation).compareTo(number) != 0) {
      throw new UnrepresentableValueException();
    }
    return Value.newBuilder().setNumberValue(approximation).build();
  }

  private static Timestamp timestamp(Instant instant) {
    return Timestamp.newBuilder()
        .setSeconds(instant.getEpochSecond())
        .setNanos(instant.getNano())
        .build();
  }
}
