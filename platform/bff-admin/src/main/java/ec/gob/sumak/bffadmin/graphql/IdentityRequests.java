package ec.gob.sumak.bffadmin.graphql;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Translates GraphQL arguments into backend requests. Only the shape of values is checked here;
 * domain rules belong to identity-svc.
 */
final class IdentityRequests {
  /** Same bound as identity-svc. */
  static final int MAX_PAGE_SIZE = 100;

  private static final String ROLE_PREFIX = "INSTITUTIONAL_ROLE_";
  private static final String STATUS_PREFIX = "INSTITUTIONAL_USER_STATUS_";

  record LinkInput(
      String issuer,
      String staffSubject,
      String initialRole,
      String scope,
      int expectedVersion,
      String commandId) {}

  record AssignInput(
      String userId, List<RoleScopeInput> assignments, int expectedVersion, String commandId) {}

  record RoleScopeInput(String role, String scope, Instant validFrom, Instant validUntil) {}

  record StatusInput(
      String userId, String status, String reason, int expectedVersion, String commandId) {}

  private IdentityRequests() {}

  static InstitutionalUsersRequest.Builder users(
      String status, String role, String cursor, int first) {
    if (first < 1 || first > MAX_PAGE_SIZE) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    var request = InstitutionalUsersRequest.newBuilder().setFirst(first);
    if (status != null) {
      request.setStatus(status(status));
    }
    if (role != null) {
      request.setRole(role(role));
    }
    if (cursor != null) {
      // An empty value means "no cursor" on the wire and would restart the listing.
      if (cursor.isEmpty()) {
        throw new ApiError(ApiError.Code.VALIDATION_FAILED);
      }
      request.setCursor(cursor);
    }
    return request;
  }

  static LinkInstitutionalUserRequest.Builder link(LinkInput input) {
    return LinkInstitutionalUserRequest.newBuilder()
        .setIssuer(input.issuer())
        .setStaffSubject(input.staffSubject())
        .setInitialRole(role(input.initialRole()))
        .setScope(input.scope())
        .setExpectedVersion(input.expectedVersion())
        .setCommandId(uuid(input.commandId()));
  }

  static AssignInstitutionalRolesRequest.Builder assign(AssignInput input) {
    return AssignInstitutionalRolesRequest.newBuilder()
        .setUserId(uuid(input.userId()))
        .addAllAssignments(input.assignments().stream().map(IdentityRequests::assignment).toList())
        .setExpectedVersion(input.expectedVersion())
        .setCommandId(uuid(input.commandId()));
  }

  static SetInstitutionalUserStatusRequest.Builder statusChange(StatusInput input) {
    return SetInstitutionalUserStatusRequest.newBuilder()
        .setUserId(uuid(input.userId()))
        .setStatus(status(input.status()))
        .setReason(input.reason())
        .setExpectedVersion(input.expectedVersion())
        .setCommandId(uuid(input.commandId()));
  }

  private static RoleAssignment assignment(RoleScopeInput input) {
    var assignment =
        RoleAssignment.newBuilder().setRole(role(input.role())).setScope(input.scope());
    if (input.validFrom() != null) {
      assignment.setValidFrom(timestamp(input.validFrom()));
    }
    if (input.validUntil() != null) {
      assignment.setValidUntil(timestamp(input.validUntil()));
    }
    return assignment.build();
  }

  private static InstitutionalRole role(String name) {
    return InstitutionalRole.valueOf(ROLE_PREFIX + name);
  }

  private static InstitutionalUserStatus status(String name) {
    return InstitutionalUserStatus.valueOf(STATUS_PREFIX + name);
  }

  private static Timestamp timestamp(Instant instant) {
    return Timestamp.newBuilder()
        .setSeconds(instant.getEpochSecond())
        .setNanos(instant.getNano())
        .build();
  }

  private static String uuid(String text) {
    try {
      // fromString also accepts abbreviated groups.
      if (UUID.fromString(text).toString().equalsIgnoreCase(text)) {
        return text;
      }
    } catch (IllegalArgumentException invalid) {
      // Rejected below; the parser message quotes the value.
    }
    throw new ApiError(ApiError.Code.VALIDATION_FAILED);
  }
}
