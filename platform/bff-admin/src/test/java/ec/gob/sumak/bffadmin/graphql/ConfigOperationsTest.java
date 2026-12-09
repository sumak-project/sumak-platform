package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsResponse;
import ec.gob.sumak.contracts.config.v1.ConfigurationRequest;
import ec.gob.sumak.contracts.config.v1.ConfigurationResponse;
import ec.gob.sumak.contracts.config.v1.ConfigurationState;
import ec.gob.sumak.contracts.config.v1.Feature;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityResponse;
import ec.gob.sumak.contracts.config.v1.ParameterVersion;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** SCRUM-81: each configuration operation maps to its RPC and back. */
class ConfigOperationsTest extends ComponentTest {
  private static final long START = 1_767_225_600L;

  @Test
  void configurationForwardsTheTokenFiltersAndDeadline() {
    CONFIG.respond(
        ConfigurationResponse.newBuilder().addParameters(ConfigOperations.parameter()).build());
    String token = ISSUER.accessToken();

    var response =
        client.post(
            token,
            ConfigOperations.CONFIGURATION,
            Map.of("keys", List.of("synthetic.key"), "asOf", "2025-12-31T19:00:00-05:00"));

    assertThat(response.errors()).isEmpty();
    assertThat(response.data())
        .isEqualTo(
            Map.of(
                "configuration",
                List.of(
                    new java.util.HashMap<>() {
                      {
                        put("key", "synthetic.key");
                        put("version", 2);
                        put("valueType", "INTEGER");
                        put("value", "7");
                        put("effectiveFrom", "2026-01-01T00:00:00Z");
                        put("effectiveUntil", null);
                        put("state", "PUBLISHED");
                      }
                    })));
    assertThat(CONFIG.calls()).hasSize(1);
    var call = CONFIG.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + token);
    assertThat(call.remainingMillis()).isBetween(1L, 1_000L);
    var request = (ConfigurationRequest) call.request();
    assertThat(request.getContext().getRequestId()).hasSize(36);
    assertThat(request.getKeysList()).containsExactly("synthetic.key");
    assertThat(request.getAsOf()).isEqualTo(Timestamp.newBuilder().setSeconds(START).build());
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void omittedFiltersStayAbsent() {
    CONFIG.respond(ConfigurationResponse.getDefaultInstance());

    var response = client.post(ISSUER.accessToken(), ConfigOperations.CONFIGURATION, Map.of());

    assertThat(response.data()).isEqualTo(Map.of("configuration", List.of()));
    var request = (ConfigurationRequest) CONFIG.calls().get(0).request();
    assertThat(request.getKeysList()).isEmpty();
    assertThat(request.hasAsOf()).isFalse();
  }

  @Test
  void ageThresholdsAreMapped() {
    CONFIG.respond(
        AgeThresholdsResponse.newBuilder()
            .setRegistrationAge(16)
            .setVoteAge(17)
            .setIncidentAge(18)
            .setRuleVersion(3)
            .build());

    var response = client.post(ISSUER.accessToken(), ConfigOperations.AGES, Map.of());

    assertThat(response.data())
        .isEqualTo(
            Map.of(
                "ageThresholds",
                Map.of("registrationAge", 16, "voteAge", 17, "incidentAge", 18, "ruleVersion", 3)));
    assertThat(((AgeThresholdsRequest) CONFIG.calls().get(0).request()).hasAsOf()).isFalse();
  }

  @Test
  void anUpdateKeepsOmittedAgesAbsentAndUsesTheCommandDeadline() {
    CONFIG.respond(
        UpdateAgeThresholdsResponse.newBuilder()
            .setVersion(4)
            .setStatus(ConfigurationState.CONFIGURATION_STATE_PUBLISHED)
            .build());

    var response =
        client.post(
            ISSUER.accessToken(),
            ConfigOperations.UPDATE,
            Map.of("input", ConfigOperations.updateInput()));

    assertThat(response.data())
        .isEqualTo(Map.of("updateAgeThresholds", Map.of("version", 4, "status", "PUBLISHED")));
    var call = CONFIG.calls().get(0);
    // Longer than the query deadline of this test, bounded by the request budget.
    assertThat(call.remainingMillis()).isBetween(1_001L, 5_000L);
    var request = (UpdateAgeThresholdsRequest) call.request();
    assertThat(request.hasRegistrationAge()).isFalse();
    assertThat(request.hasVoteAge()).isTrue();
    assertThat(request.getVoteAge()).isZero();
    assertThat(request.hasIncidentAge()).isFalse();
    assertThat(request.getEffectiveFrom().getSeconds()).isEqualTo(START);
    assertThat(request.getExpectedVersion()).isEqualTo(3);
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
  }

  @Test
  void featuresReportedByTheBackendAreMapped() {
    CONFIG.respond(
        FeatureAvailabilityResponse.newBuilder()
            .addFeatures(
                Feature.newBuilder().setFeature("synthetic").setVersion(1).setEnabled(true))
            .build());

    var response = client.post(ISSUER.accessToken(), ConfigOperations.FEATURES, Map.of());

    assertThat(response.data())
        .isEqualTo(
            Map.of(
                "featureAvailability",
                List.of(Map.of("feature", "synthetic", "version", 1, "enabled", true))));
  }

  @Test
  void aParameterWithoutStartOrStateFailsInsteadOfBeingCompleted() {
    for (ParameterVersion invalid :
        List.of(
            ConfigOperations.parameter().toBuilder().clearEffectiveFrom().build(),
            ConfigOperations.parameter().toBuilder().clearState().build())) {
      CONFIG.respond(ConfigurationResponse.newBuilder().addParameters(invalid).build());

      client
          .post(ISSUER.accessToken(), ConfigOperations.CONFIGURATION, Map.of())
          .assertRejected("INTERNAL");
    }
  }

  @Test
  void aVersionOutsideTheGraphQlIntRangeFailsSafely() {
    CONFIG.respond(
        AgeThresholdsResponse.newBuilder().setRuleVersion(Integer.MAX_VALUE + 1L).build());

    client.post(ISSUER.accessToken(), ConfigOperations.AGES, Map.of()).assertRejected("INTERNAL");
  }
}
