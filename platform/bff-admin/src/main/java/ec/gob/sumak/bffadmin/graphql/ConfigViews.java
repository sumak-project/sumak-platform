package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.config.v1.AgeThresholdsResponse;
import ec.gob.sumak.contracts.config.v1.ConfigurationResponse;
import ec.gob.sumak.contracts.config.v1.ConfigurationState;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityResponse;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsResponse;
import java.time.Instant;
import java.util.List;

/**
 * Response types of the configuration contract, built from config-svc messages. A value the
 * contract cannot represent fails the field; nothing is truncated or invented.
 */
final class ConfigViews {
  private static final String STATE_PREFIX = "CONFIGURATION_STATE_";

  record ParameterVersion(
      String key,
      int version,
      String valueType,
      String value,
      Instant effectiveFrom,
      Instant effectiveUntil,
      String state) {}

  record AgeThresholds(int registrationAge, int voteAge, int incidentAge, int ruleVersion) {}

  record AgeThresholdsUpdate(int version, String status) {}

  record FeatureAvailability(String feature, int version, boolean enabled) {}

  private ConfigViews() {}

  static List<ParameterVersion> parameters(ConfigurationResponse source) {
    return source.getParametersList().stream().map(ConfigViews::parameter).toList();
  }

  static AgeThresholds ageThresholds(AgeThresholdsResponse source) {
    return new AgeThresholds(
        source.getRegistrationAge(),
        source.getVoteAge(),
        source.getIncidentAge(),
        Wire.version(source.getRuleVersion()));
  }

  static AgeThresholdsUpdate update(UpdateAgeThresholdsResponse source) {
    return new AgeThresholdsUpdate(Wire.version(source.getVersion()), state(source.getStatus()));
  }

  static List<FeatureAvailability> features(FeatureAvailabilityResponse source) {
    return source.getFeaturesList().stream()
        .map(
            feature ->
                new FeatureAvailability(
                    feature.getFeature(), Wire.version(feature.getVersion()), feature.getEnabled()))
        .toList();
  }

  private static ParameterVersion parameter(
      ec.gob.sumak.contracts.config.v1.ParameterVersion source) {
    return new ParameterVersion(
        source.getKey(),
        Wire.version(source.getVersion()),
        source.getValueType(),
        source.getValue(),
        // A missing start is not replaced by the epoch; the non-null field fails instead.
        source.hasEffectiveFrom() ? Wire.instant(source.getEffectiveFrom()) : null,
        source.hasEffectiveUntil() ? Wire.instant(source.getEffectiveUntil()) : null,
        state(source.getState()));
  }

  /** Unspecified and unknown values keep a name that the GraphQL enum rejects. */
  private static String state(ConfigurationState state) {
    return state.name().replace(STATE_PREFIX, "");
  }
}
