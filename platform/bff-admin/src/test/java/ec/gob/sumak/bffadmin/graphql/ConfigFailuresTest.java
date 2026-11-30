package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import io.grpc.Status;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SCRUM-81: rejected callers, config-svc failures and invalid values. */
class ConfigFailuresTest extends ComponentTest {

  @ParameterizedTest
  @ValueSource(strings = {"CONFIGURATION", "AGES", "FEATURES", "UPDATE"})
  void missingTokenNeverReachesTheBackend(String operation) {
    client.post(null, document(operation), variables(operation)).assertRejected("UNAUTHENTICATED");

    assertThat(CONFIG.calls()).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "UNAUTHENTICATED,UNAUTHENTICATED",
    "PERMISSION_DENIED,FORBIDDEN",
    "NOT_FOUND,NOT_FOUND",
    "INVALID_ARGUMENT,VALIDATION_FAILED",
    "ABORTED,CONFLICT",
    "FAILED_PRECONDITION,PRECONDITION_FAILED",
    "UNAVAILABLE,UNAVAILABLE",
    "INTERNAL,INTERNAL"
  })
  void backendStatusBecomesACodeWithoutDetailOrRetry(Status.Code status, String code) {
    CONFIG.fail(Status.fromCode(status));

    var response = client.post(ISSUER.accessToken(), ConfigOperations.UPDATE, variables("UPDATE"));

    response.assertRejected(code);
    assertThat(response.body().toString()).doesNotContain("secret-backend-detail");
    assertThat(CONFIG.calls()).hasSize(1);
  }

  @Test
  void unimplementedFeatureAvailabilityReportsNoFeatures() {
    CONFIG.fail(Status.UNIMPLEMENTED);

    var response = client.post(ISSUER.accessToken(), ConfigOperations.FEATURES, Map.of());

    response.assertRejected("INTERNAL");
    assertThat(response.body().toString()).doesNotContain("secret-backend-detail");
    assertThat(CONFIG.calls()).hasSize(1);
  }

  @Test
  void aSilentBackendEndsAtTheQueryDeadline() {
    CONFIG.neverAnswer();
    long start = System.nanoTime();

    client
        .post(ISSUER.accessToken(), ConfigOperations.AGES, Map.of())
        .assertRejected("DEADLINE_EXCEEDED");

    assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(4_000);
    assertThat(CONFIG.calls()).hasSize(1);
  }

  @Test
  void invalidArgumentsNeverReachTheBackend() {
    String token = ISSUER.accessToken();
    var badCommand = new HashMap<>(ConfigOperations.updateInput());
    badCommand.put("commandId", "synthetic-identifier");
    var badDate = new HashMap<>(ConfigOperations.updateInput());
    badDate.put("effectiveFrom", "2026-01-01");

    for (var input : java.util.List.of(badCommand, badDate)) {
      client
          .post(token, ConfigOperations.UPDATE, Map.of("input", input))
          .assertRejected("VALIDATION_FAILED");
    }
    client
        .post(token, ConfigOperations.CONFIGURATION, Map.of("asOf", "synthetic-date"))
        .assertRejected("VALIDATION_FAILED");
    assertThat(CONFIG.calls()).isEmpty();
  }

  private static String document(String operation) {
    return switch (operation) {
      case "CONFIGURATION" -> ConfigOperations.CONFIGURATION;
      case "AGES" -> ConfigOperations.AGES;
      case "FEATURES" -> ConfigOperations.FEATURES;
      default -> ConfigOperations.UPDATE;
    };
  }

  private static Map<String, Object> variables(String operation) {
    return "UPDATE".equals(operation) ? Map.of("input", ConfigOperations.updateInput()) : Map.of();
  }
}
