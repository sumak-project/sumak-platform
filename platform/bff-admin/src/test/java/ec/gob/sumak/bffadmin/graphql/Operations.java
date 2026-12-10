package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.auth.v1.AccountSummary;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUser;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import java.util.List;
import java.util.Map;

/** Documents, inputs and backend answers shared by the component tests. Synthetic values only. */
final class Operations {
  static final String ACCOUNT = "11111111-1111-1111-1111-111111111111";
  static final String COMMAND = "22222222-2222-2222-2222-222222222222";
  static final String ROLES = "roles { role scope validFrom validUntil }";
  static final String USER = "{ accountRef status " + ROLES + " version }";

  static final String ME =
      "{ myAdminIdentity { accountRef " + ROLES + " effectiveActions scopes version } }";
  static final String USERS =
      """
      query($status: InstitutionalUserStatus, $role: InstitutionalRole, $cursor: String,
          $first: Int! = 20) {
        institutionalUsers(status: $status, role: $role, cursor: $cursor, first: $first) {
          edges { cursor node { accountRef issuer staffSubject status version %s } }
          pageInfo { endCursor hasNextPage }
        }
      }
      """
          .formatted(ROLES);
  static final String LINK =
      "mutation($input: LinkInstitutionalUserInput!) { linkInstitutionalUser(input: $input) "
          + USER
          + " }";
  static final String ASSIGN =
      "mutation($input: AssignInstitutionalRolesInput!) { assignInstitutionalRoles(input: $input) "
          + USER
          + " }";
  static final String STATUS =
      "mutation($input: SetInstitutionalUserStatusInput!) {"
          + " setInstitutionalUserStatus(input: $input) "
          + USER
          + " }";

  private Operations() {}

  static Map<String, Object> linkInput() {
    return Map.of(
        "issuer", "https://issuer.example/realms/synthetic",
        "staffSubject", "synthetic-staff",
        "initialRole", "SUPER_ADMINISTRATOR",
        "scope", "GLOBAL",
        "expectedVersion", 0,
        "commandId", COMMAND);
  }

  static Map<String, Object> assignInput() {
    return Map.of(
        "userId",
        ACCOUNT,
        "assignments",
        List.of(
            Map.of(
                "role", "WORKS_AND_FINANCE_ADMINISTRATOR",
                "scope", "WORKS:synthetic",
                "validFrom", "2026-01-01T05:00:00-05:00",
                "validUntil", "2027-01-01T00:00:00.5Z")),
        "expectedVersion",
        3,
        "commandId",
        COMMAND);
  }

  static Map<String, Object> statusInput() {
    return Map.of(
        "userId",
        ACCOUNT,
        "status",
        "SUSPENDED",
        "reason",
        "SYNTHETIC_REASON",
        "expectedVersion",
        4,
        "commandId",
        COMMAND);
  }

  static RoleAssignment role() {
    return RoleAssignment.newBuilder()
        .setRole(InstitutionalRole.INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR)
        .setScope("GLOBAL")
        .setValidFrom(com.google.protobuf.Timestamp.newBuilder().setSeconds(1_767_225_600L).build())
        .build();
  }

  static MyAdminIdentityResponse me(long version) {
    return MyAdminIdentityResponse.newBuilder()
        .setAccountRef(ACCOUNT)
        .addRoles(role())
        .addEffectiveActions("identity.users.read")
        .addScopes("GLOBAL")
        .setVersion(version)
        .build();
  }

  static InstitutionalUser user() {
    return InstitutionalUser.newBuilder()
        .setAccountRef(ACCOUNT)
        .setStatus(InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_ACTIVE)
        .addRoles(role())
        .setVersion(5)
        .build();
  }

  static AccountSummary summary(String accountRef) {
    return AccountSummary.newBuilder()
        .setAccountRef(accountRef)
        .setIssuer("https://issuer.example/realms/synthetic")
        .setStaffSubject("synthetic-staff")
        .setStatus(InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_PENDING)
        .setVersion(1)
        .build();
  }

  static InstitutionalUsersResponse page() {
    return InstitutionalUsersResponse.newBuilder()
        .addUsers(summary(ACCOUNT))
        .addUsers(summary(COMMAND))
        .setEndCursor("c3ludGhldGlj")
        .setHasNextPage(true)
        .build();
  }
}
