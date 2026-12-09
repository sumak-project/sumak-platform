package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.bffadmin.support.LocalIssuer;
import io.grpc.Status;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** SCRUM-69: rejected callers, backend failures and invalid values. */
class IdentityFailuresTest extends ComponentTest {

  @ParameterizedTest
  @ValueSource(strings = {"ME", "USERS", "LINK", "ASSIGN", "STATUS"})
  void missingTokenNeverReachesTheBackend(String operation) {
    client.post(null, document(operation), variables(operation)).assertRejected("UNAUTHENTICATED");

    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void invalidTokensNeverReachTheBackend() {
    var expired =
        ISSUER.sign(
            LocalIssuer.accessClaims()
                .expirationTime(new Date(System.currentTimeMillis() - 120_000)));
    var wrongAudience = ISSUER.sign(LocalIssuer.accessClaims().audience("other"));

    for (String token : List.of("synthetic-not-a-token", expired, wrongAudience)) {
      client.post(token, Operations.ME, Map.of()).assertRejected("UNAUTHENTICATED");
    }

    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void anUnauthenticatedCallerLearnsNothingAboutInvalidArguments() {
    client.post(null, Operations.USERS, Map.of("first", 1000)).assertRejected("UNAUTHENTICATED");
  }

  @ParameterizedTest
  @CsvSource({
    "UNAUTHENTICATED,UNAUTHENTICATED",
    "PERMISSION_DENIED,FORBIDDEN",
    "NOT_FOUND,NOT_FOUND",
    "INVALID_ARGUMENT,VALIDATION_FAILED",
    "ABORTED,CONFLICT",
    "ALREADY_EXISTS,CONFLICT",
    "FAILED_PRECONDITION,PRECONDITION_FAILED",
    "RESOURCE_EXHAUSTED,RATE_LIMITED",
    "UNAVAILABLE,UNAVAILABLE",
    "DEADLINE_EXCEEDED,DEADLINE_EXCEEDED",
    "INTERNAL,INTERNAL",
    "UNKNOWN,INTERNAL",
    "UNIMPLEMENTED,INTERNAL"
  })
  void backendStatusBecomesACodeWithoutDetailOrPartialData(Status.Code status, String code) {
    IDENTITY.fail(Status.fromCode(status));

    var response =
        client.post(
            ISSUER.accessToken(), Operations.STATUS, Map.of("input", Operations.statusInput()));

    response.assertRejected(code);
    assertThat(response.body().toString())
        .doesNotContain("secret-backend-detail", Operations.ACCOUNT);
    // No retry.
    assertThat(IDENTITY.calls()).hasSize(1);
  }

  @Test
  void aSilentBackendEndsAtTheQueryDeadline() {
    IDENTITY.neverAnswer();
    long start = System.nanoTime();

    client.post(ISSUER.accessToken(), Operations.ME, Map.of()).assertRejected("DEADLINE_EXCEEDED");

    assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(4_000);
    assertThat(IDENTITY.calls()).hasSize(1);
  }

  @Test
  void aVersionOutsideTheGraphQlIntRangeFailsSafely() {
    IDENTITY.respond(Operations.me(Integer.MAX_VALUE + 1L));

    var response = client.post(ISSUER.accessToken(), Operations.ME, Map.of());

    response.assertRejected("INTERNAL");
    assertThat(response.body().toString()).doesNotContain("2147483648");
  }

  @Test
  void anUnknownBackendEnumFailsWithoutPartialData() {
    IDENTITY.respond(Operations.user().toBuilder().setStatusValue(99).build());

    client
        .post(ISSUER.accessToken(), Operations.STATUS, Map.of("input", Operations.statusInput()))
        .assertRejected("INTERNAL");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "1-1-1-1-1", "synthetic-identifier"})
  void invalidIdentifiersAreRejected(String id) {
    for (String field : List.of("userId", "commandId")) {
      var input = new HashMap<>(Operations.statusInput());
      input.put(field, id);

      client
          .post(ISSUER.accessToken(), Operations.STATUS, Map.of("input", input))
          .assertRejected("VALIDATION_FAILED");
    }
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"synthetic-date", "2026-01-01", "2026-01-01T00:00:00", "+10000-01-01T00:00:00Z"})
  void invalidDateTimesAreRejectedWithoutEchoingThem(String dateTime) {
    var input = new HashMap<>(Operations.assignInput());
    input.put(
        "assignments",
        List.of(Map.of("role", "CITIZEN", "scope", "GLOBAL", "validFrom", dateTime)));

    var response = client.post(ISSUER.accessToken(), Operations.ASSIGN, Map.of("input", input));

    response.assertRejected("VALIDATION_FAILED");
    assertThat(response.body().toString()).doesNotContain(dateTime);
    var literal =
        ("mutation { assignInstitutionalRoles(input: {userId: \"%s\", commandId: \"%s\","
                + " expectedVersion: 1, assignments: [{role: CITIZEN, scope: \"GLOBAL\","
                + " validFrom: \"%s\"}]}) { version } }")
            .formatted(Operations.ACCOUNT, Operations.COMMAND, dateTime);
    client.post(ISSUER.accessToken(), literal, Map.of()).assertRejected("VALIDATION_FAILED");
    assertThat(IDENTITY.calls()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(ints = {-1000000, 0, 101, Integer.MAX_VALUE})
  void pageSizeIsBounded(int first) {
    client
        .post(
            ISSUER.accessToken(),
            "query($first: Int!) { institutionalUsers(first: $first) { pageInfo { hasNextPage }"
                + " } }",
            Map.of("first", first))
        .assertRejected("VALIDATION_FAILED");

    assertThat(IDENTITY.calls()).isEmpty();
  }

  @Test
  void invalidDocumentsAndVariablesAreSanitized() {
    String token = ISSUER.accessToken();
    var overflow = new HashMap<>(Operations.statusInput());
    overflow.put("expectedVersion", 2_147_483_648L);
    var unknownEnum = new HashMap<>(Operations.statusInput());
    unknownEnum.put("status", "synthetic-status");

    for (var input : List.of(overflow, unknownEnum)) {
      client
          .post(token, Operations.STATUS, Map.of("input", input))
          .assertRejected("VALIDATION_FAILED");
    }
    client.post(token, "{ synthetic", Map.of()).assertRejected("VALIDATION_FAILED");
    client.post(token, "{ syntheticField }", Map.of()).assertRejected("VALIDATION_FAILED");
    client
        .post(token, "{ institutionalUsers(cursor: \"\") { pageInfo { hasNextPage } } }", Map.of())
        .assertRejected("VALIDATION_FAILED");
    assertThat(IDENTITY.calls()).isEmpty();
  }

  private static String document(String operation) {
    return switch (operation) {
      case "ME" -> Operations.ME;
      case "USERS" -> Operations.USERS;
      case "LINK" -> Operations.LINK;
      case "ASSIGN" -> Operations.ASSIGN;
      default -> Operations.STATUS;
    };
  }

  private static Map<String, Object> variables(String operation) {
    return switch (operation) {
      case "LINK" -> Map.of("input", Operations.linkInput());
      case "ASSIGN" -> Map.of("input", Operations.assignInput());
      case "STATUS" -> Map.of("input", Operations.statusInput());
      default -> Map.of();
    };
  }
}
