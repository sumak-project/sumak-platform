package ec.gob.sumak.identity.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.infrastructure.config.EventEnvironment;
import org.junit.jupiter.api.Test;

/** SCRUM-227: the validator rejects the pre-alignment shapes and accepts the contract ones. */
class AsyncApiContractTest {
  private static final String ID = "11111111-1111-4111-8111-111111111111";

  private static String event(String type, String payload) {
    return """
        {"eventId":"%s","eventType":"%s","schemaVersion":1,"producer":"identity-svc",
         "aggregateType":"identity","aggregateRef":"%s","aggregateVersion":"2",
         "occurredAt":"2026-12-06T12:00:00.5Z","environment":"dev","audience":"restricted",
         "payload":%s}"""
        .formatted(ID, type, ID, payload);
  }

  @Test
  void acceptsTheThreeFactsInTheContractShape() {
    assertThat(
            AsyncApiContract.violations(
                "IdentityLinked",
                event(
                    "IdentityLinked",
                    "{\"accountRef\":\""
                        + ID
                        + "\",\"channel\":\"ADMIN_WEB\","
                        + "\"status\":\"PENDING\",\"version\":\"1\"}")))
        .isEmpty();
    assertThat(
            AsyncApiContract.violations(
                "RoleAssignmentChanged",
                event(
                    "RoleAssignmentChanged",
                    "{\"accountRef\":\""
                        + ID
                        + "\",\"authorizationVersion\":\"2\","
                        + "\"affectedScopeRef\":\"00000000-0000-0000-0000-000000000000\"}")))
        .isEmpty();
    assertThat(
            AsyncApiContract.violations(
                "AccountSuspended",
                event(
                    "AccountSuspended",
                    "{\"accountRef\":\""
                        + ID
                        + "\",\"status\":\"SUSPENDED\","
                        + "\"authorizationVersion\":\"2\"}")))
        .isEmpty();
  }

  @Test
  void rejectsStaffChannelNumericVersionGlobalScopeAndLegacyAggregateId() {
    var linked =
        AsyncApiContract.violations(
            "IdentityLinked",
            event(
                "IdentityLinked",
                "{\"accountRef\":\""
                    + ID
                    + "\",\"channel\":\"STAFF\","
                    + "\"status\":\"PENDING\",\"version\":1}"));
    assertThat(linked).anyMatch(v -> v.contains("channel")).anyMatch(v -> v.contains("version"));
    assertThat(
            AsyncApiContract.violations(
                "RoleAssignmentChanged",
                event(
                    "RoleAssignmentChanged",
                    "{\"accountRef\":\""
                        + ID
                        + "\",\"authorizationVersion\":\"2\","
                        + "\"affectedScopeRef\":\"GLOBAL\"}")))
        .anyMatch(v -> v.contains("affectedScopeRef"));
    assertThat(
            AsyncApiContract.violations(
                "AccountSuspended",
                event("AccountSuspended", "{}").replace("\"aggregateRef\"", "\"aggregateId\"")))
        .anyMatch(v -> v.contains("aggregateId"))
        .anyMatch(v -> v.contains("aggregateRef"));
  }

  @Test
  void environmentIsMappedToTheContractEnumOrRejected() {
    assertThat(EventEnvironment.resolve("PROD")).isEqualTo("prod");
    assertThat(EventEnvironment.resolve("LOCAL")).isEqualTo("dev");
    assertThat(EventEnvironment.resolve("unknown")).isEqualTo("dev");
    assertThatThrownBy(() -> EventEnvironment.resolve("staging"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
