package ec.gob.sumak.bffadmin.graphql;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.config.v1.ConfigurationState;
import ec.gob.sumak.contracts.config.v1.ParameterVersion;
import java.util.Map;

/** Configuration documents, inputs and backend answers. Synthetic values only. */
final class ConfigOperations {
  static final String CONFIGURATION =
      "query($keys: [String!], $asOf: DateTime) { configuration(keys: $keys, asOf: $asOf)"
          + " { key version valueType value effectiveFrom effectiveUntil state } }";
  static final String AGES =
      "{ ageThresholds { registrationAge voteAge incidentAge ruleVersion } }";
  static final String FEATURES = "{ featureAvailability { feature version enabled } }";
  static final String UPDATE =
      "mutation($input: UpdateAgeThresholdsInput!) { updateAgeThresholds(input: $input)"
          + " { version status } }";

  private ConfigOperations() {}

  static Map<String, Object> updateInput() {
    return Map.of(
        "voteAge",
        0,
        "effectiveFrom",
        "2026-01-01T00:00:00Z",
        "expectedVersion",
        3,
        "commandId",
        Operations.COMMAND);
  }

  static ParameterVersion parameter() {
    return ParameterVersion.newBuilder()
        .setKey("synthetic.key")
        .setVersion(2)
        .setValueType("INTEGER")
        .setValue("7")
        .setEffectiveFrom(Timestamp.newBuilder().setSeconds(1_767_225_600L))
        .setState(ConfigurationState.CONFIGURATION_STATE_PUBLISHED)
        .build();
  }
}
