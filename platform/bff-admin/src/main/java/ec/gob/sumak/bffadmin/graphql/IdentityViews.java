package ec.gob.sumak.bffadmin.graphql;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Response types of the GraphQL contract, built from backend messages. A value the contract cannot
 * represent fails the field; nothing is truncated or invented.
 */
final class IdentityViews {
  private static final String ROLE_PREFIX = "INSTITUTIONAL_ROLE_";
  private static final String STATUS_PREFIX = "INSTITUTIONAL_USER_STATUS_";

  /**
   * The backend returns a cursor for the end of a page only. Other edges get this value, which
   * identity-svc rejects as an invalid cursor instead of skipping or restarting a listing.
   */
  static final String UNAVAILABLE_CURSOR = "-";

  record AdminIdentity(
      String accountRef,
      List<RoleAssignment> roles,
      List<String> effectiveActions,
      List<String> scopes,
      int version) {}

  record InstitutionalUser(
      String accountRef, String status, List<RoleAssignment> roles, int version) {}

  record AccountSummary(
      String accountRef,
      String issuer,
      String staffSubject,
      String status,
      List<RoleAssignment> roles,
      int version) {}

  record AccountSummaryConnection(List<AccountSummaryEdge> edges, PageInfo pageInfo) {}

  record AccountSummaryEdge(String cursor, AccountSummary node) {}

  record PageInfo(String endCursor, boolean hasNextPage) {}

  record RoleAssignment(String role, String scope, Instant validFrom, Instant validUntil) {}

  private IdentityViews() {}

  static AdminIdentity adminIdentity(MyAdminIdentityResponse source) {
    return new AdminIdentity(
        source.getAccountRef(),
        roles(source.getRolesList()),
        List.copyOf(source.getEffectiveActionsList()),
        List.copyOf(source.getScopesList()),
        version(source.getVersion()));
  }

  static InstitutionalUser user(ec.gob.sumak.contracts.auth.v1.InstitutionalUser source) {
    return new InstitutionalUser(
        source.getAccountRef(),
        status(source.getStatus().name()),
        roles(source.getRolesList()),
        version(source.getVersion()));
  }

  static AccountSummaryConnection connection(InstitutionalUsersResponse source) {
    String endCursor = source.getEndCursor().isEmpty() ? null : source.getEndCursor();
    var edges = new ArrayList<AccountSummaryEdge>();
    for (int index = 0; index < source.getUsersCount(); index++) {
      boolean last = index == source.getUsersCount() - 1;
      edges.add(
          new AccountSummaryEdge(
              last && endCursor != null ? endCursor : UNAVAILABLE_CURSOR,
              summary(source.getUsers(index))));
    }
    return new AccountSummaryConnection(edges, new PageInfo(endCursor, source.getHasNextPage()));
  }

  private static AccountSummary summary(ec.gob.sumak.contracts.auth.v1.AccountSummary source) {
    return new AccountSummary(
        source.getAccountRef(),
        source.getIssuer(),
        source.getStaffSubject(),
        status(source.getStatus().name()),
        roles(source.getRolesList()),
        version(source.getVersion()));
  }

  private static List<RoleAssignment> roles(
      List<ec.gob.sumak.contracts.auth.v1.RoleAssignment> source) {
    return source.stream()
        .map(
            role ->
                new RoleAssignment(
                    // Unknown values keep their name, which the GraphQL enum rejects.
                    role.getRole().name().replace(ROLE_PREFIX, ""),
                    role.getScope(),
                    role.hasValidFrom() ? instant(role.getValidFrom()) : null,
                    role.hasValidUntil() ? instant(role.getValidUntil()) : null))
        .toList();
  }

  private static String status(String name) {
    return name.replace(STATUS_PREFIX, "");
  }

  private static Instant instant(Timestamp source) {
    return Instant.ofEpochSecond(source.getSeconds(), source.getNanos());
  }

  /** The contract exposes the 64-bit version as a 32-bit GraphQL Int. */
  private static int version(long version) {
    if (version < Integer.MIN_VALUE || version > Integer.MAX_VALUE) {
      throw new ApiError(ApiError.Code.INTERNAL);
    }
    return (int) version;
  }
}
