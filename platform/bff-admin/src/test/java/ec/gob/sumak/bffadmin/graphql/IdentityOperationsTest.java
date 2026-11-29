package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** SCRUM-69: each operation reaches its RPC with the token and maps the answer. */
class IdentityOperationsTest extends ComponentTest {
  private static final Map<String, Object> ROLE =
      new java.util.HashMap<>(
          Map.of(
              "role", "SUPER_ADMINISTRATOR",
              "scope", "GLOBAL",
              "validFrom", "2026-01-01T00:00:00Z"));

  static {
    ROLE.put("validUntil", null);
  }

  @Test
  void myAdminIdentityForwardsTheTokenAndARequestId() {
    IDENTITY.respond(Operations.me(7));
    String token = ISSUER.accessToken();

    var response = client.post(token, Operations.ME, Map.of());

    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get("myAdminIdentity"))
        .isEqualTo(
            Map.of(
                "accountRef", Operations.ACCOUNT,
                "roles", List.of(ROLE),
                "effectiveActions", List.of("identity.users.read"),
                "scopes", List.of("GLOBAL"),
                "version", 7));
    assertThat(IDENTITY.calls()).hasSize(1);
    var call = IDENTITY.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + token);
    var request = (MyAdminIdentityRequest) call.request();
    var requestId = request.getContext().getRequestId();
    assertThat(UUID.fromString(requestId).toString()).isEqualTo(requestId);
    assertThat(call.remainingMillis()).isBetween(1L, 1_000L);
  }

  @Test
  void institutionalUsersSendsFiltersAndExposesOnlyTheEndCursorAsResumable() {
    IDENTITY.respond(Operations.page());

    var response =
        client.post(
            ISSUER.accessToken(),
            Operations.USERS,
            Map.of("status", "PENDING", "role", "CITIZEN", "cursor", "previous", "first", 100));

    assertThat(response.errors()).isEmpty();
    @SuppressWarnings("unchecked")
    var connection = (Map<String, Object>) response.data().get("institutionalUsers");
    assertThat(connection.get("pageInfo"))
        .isEqualTo(Map.of("endCursor", "c3ludGhldGlj", "hasNextPage", true));
    assertThat(connection.get("edges"))
        .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
        .extracting("cursor")
        .containsExactly("-", "c3ludGhldGlj");
    var request = (InstitutionalUsersRequest) IDENTITY.calls().get(0).request();
    assertThat(request.getStatus())
        .isEqualTo(InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_PENDING);
    assertThat(request.getRole()).isEqualTo(InstitutionalRole.INSTITUTIONAL_ROLE_CITIZEN);
    assertThat(request.getCursor()).isEqualTo("previous");
    assertThat(request.getFirst()).isEqualTo(100);
    assertThat(request.getContext().getRequestId()).isNotEmpty();
  }

  @Test
  void institutionalUsersDefaultsToTwentyWithoutFilters() {
    IDENTITY.respond(
        ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse.getDefaultInstance());

    var response =
        client.post(
            ISSUER.accessToken(),
            "{ institutionalUsers { edges { cursor } pageInfo { endCursor hasNextPage } } }",
            Map.of());

    assertThat(response.errors()).isEmpty();
    var request = (InstitutionalUsersRequest) IDENTITY.calls().get(0).request();
    assertThat(request.getFirst()).isEqualTo(20);
    assertThat(request.getStatusValue()).isZero();
    assertThat(request.getRoleValue()).isZero();
    assertThat(request.getCursor()).isEmpty();
  }

  @Test
  void linkInstitutionalUserSendsTheCommand() {
    IDENTITY.respond(Operations.user());

    var response =
        client.post(ISSUER.accessToken(), Operations.LINK, Map.of("input", Operations.linkInput()));

    assertUser(response, "linkInstitutionalUser");
    var request = (LinkInstitutionalUserRequest) IDENTITY.calls().get(0).request();
    assertThat(request.getIssuer()).isEqualTo("https://issuer.example/realms/synthetic");
    assertThat(request.getStaffSubject()).isEqualTo("synthetic-staff");
    assertThat(request.getInitialRole())
        .isEqualTo(InstitutionalRole.INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR);
    assertThat(request.getScope()).isEqualTo("GLOBAL");
    assertThat(request.getExpectedVersion()).isZero();
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
    assertThat(IDENTITY.calls().get(0).remainingMillis()).isBetween(1_000L, 5_000L);
  }

  @Test
  void assignInstitutionalRolesConvertsDateTimes() {
    IDENTITY.respond(Operations.user());

    var response =
        client.post(
            ISSUER.accessToken(), Operations.ASSIGN, Map.of("input", Operations.assignInput()));

    assertUser(response, "assignInstitutionalRoles");
    var request = (AssignInstitutionalRolesRequest) IDENTITY.calls().get(0).request();
    assertThat(request.getUserId()).isEqualTo(Operations.ACCOUNT);
    assertThat(request.getExpectedVersion()).isEqualTo(3);
    var assignment = request.getAssignments(0);
    assertThat(assignment.getScope()).isEqualTo("WORKS:synthetic");
    assertThat(assignment.getValidFrom())
        .isEqualTo(Timestamp.newBuilder().setSeconds(1_767_261_600L).build());
    assertThat(assignment.getValidUntil().getNanos()).isEqualTo(500_000_000);
  }

  @Test
  void setInstitutionalUserStatusSendsTheCommand() {
    IDENTITY.respond(Operations.user());

    var response =
        client.post(
            ISSUER.accessToken(), Operations.STATUS, Map.of("input", Operations.statusInput()));

    assertUser(response, "setInstitutionalUserStatus");
    var request = (SetInstitutionalUserStatusRequest) IDENTITY.calls().get(0).request();
    assertThat(request.getStatus())
        .isEqualTo(InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_SUSPENDED);
    assertThat(request.getReason()).isEqualTo("SYNTHETIC_REASON");
    assertThat(request.getExpectedVersion()).isEqualTo(4);
  }

  private static void assertUser(GraphQlTestClient.Response response, String operation) {
    assertThat(response.errors()).isEmpty();
    assertThat(response.data().get(operation))
        .isEqualTo(
            Map.of(
                "accountRef",
                Operations.ACCOUNT,
                "status",
                "ACTIVE",
                "roles",
                List.of(ROLE),
                "version",
                5));
  }
}
