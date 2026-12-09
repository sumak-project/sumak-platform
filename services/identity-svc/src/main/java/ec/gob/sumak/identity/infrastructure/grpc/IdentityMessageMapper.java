package ec.gob.sumak.identity.infrastructure.grpc;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.auth.v1.AccountSummary;
import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUser;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import ec.gob.sumak.identity.application.AdminIdentity;
import ec.gob.sumak.identity.application.AssignInstitutionalRolesCommand;
import ec.gob.sumak.identity.application.InstitutionalUsersPage;
import ec.gob.sumak.identity.application.InstitutionalUsersQuery;
import ec.gob.sumak.identity.application.LinkInstitutionalUserCommand;
import ec.gob.sumak.identity.application.RoleScope;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusCommand;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Translates between contract messages and application types. A value the application cannot accept
 * raises {@link IllegalArgumentException}.
 */
final class IdentityMessageMapper {
  private static final String ROLE_PREFIX = "INSTITUTIONAL_ROLE_";
  private static final String STATUS_PREFIX = "INSTITUTIONAL_USER_STATUS_";
  // Range of google.protobuf.Timestamp: years 0001 to 9999.
  private static final long MIN_SECONDS = -62_135_596_800L;
  private static final long MAX_SECONDS = 253_402_300_799L;

  private IdentityMessageMapper() {}

  static InstitutionalUsersQuery query(UUID actor, InstitutionalUsersRequest request) {
    return new InstitutionalUsersQuery(
        actor,
        request.getStatus() == InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_UNSPECIFIED
            ? null
            : status(request.getStatus()),
        request.getRole() == InstitutionalRole.INSTITUTIONAL_ROLE_UNSPECIFIED
            ? null
            : role(request.getRole()),
        request.getCursor().isEmpty() ? null : request.getCursor(),
        request.getFirst());
  }

  static LinkInstitutionalUserCommand command(UUID actor, LinkInstitutionalUserRequest request) {
    return new LinkInstitutionalUserCommand(
        actor,
        request.getIssuer(),
        request.getStaffSubject(),
        role(request.getInitialRole()),
        InstitutionalScope.parse(request.getScope()),
        request.getExpectedVersion(),
        uuid(request.getCommandId(), "command_id"));
  }

  static AssignInstitutionalRolesCommand command(
      UUID actor, AssignInstitutionalRolesRequest request) {
    return new AssignInstitutionalRolesCommand(
        actor,
        uuid(request.getUserId(), "user_id"),
        request.getAssignmentsList().stream().map(IdentityMessageMapper::roleScope).toList(),
        request.getExpectedVersion(),
        uuid(request.getCommandId(), "command_id"));
  }

  static SetInstitutionalUserStatusCommand command(
      UUID actor, SetInstitutionalUserStatusRequest request) {
    return new SetInstitutionalUserStatusCommand(
        actor,
        uuid(request.getUserId(), "user_id"),
        status(request.getStatus()),
        request.getReason(),
        request.getExpectedVersion(),
        uuid(request.getCommandId(), "command_id"));
  }

  static MyAdminIdentityResponse response(AdminIdentity identity) {
    return MyAdminIdentityResponse.newBuilder()
        .setAccountRef(identity.accountRef().toString())
        .addAllRoles(roles(identity.roles()))
        .addAllEffectiveActions(identity.effectiveActions())
        .addAllScopes(identity.scopes())
        .setVersion(identity.version())
        .build();
  }

  static InstitutionalUsersResponse response(InstitutionalUsersPage page) {
    var response =
        InstitutionalUsersResponse.newBuilder()
            .addAllUsers(page.edges().stream().map(edge -> summary(edge.node())).toList())
            .setHasNextPage(page.hasNextPage());
    if (page.endCursor() != null) {
      response.setEndCursor(page.endCursor());
    }
    return response.build();
  }

  static InstitutionalUser user(
      UUID accountRef,
      AccountStatus status,
      List<ec.gob.sumak.identity.domain.RoleAssignment> roles,
      long version) {
    return InstitutionalUser.newBuilder()
        .setAccountRef(accountRef.toString())
        .setStatus(status(status))
        .addAllRoles(roles(roles))
        .setVersion(version)
        .build();
  }

  private static AccountSummary summary(InstitutionalUsersPage.AccountSummary account) {
    return AccountSummary.newBuilder()
        .setAccountRef(account.accountRef().toString())
        .setIssuer(account.issuer())
        .setStaffSubject(account.staffSubject())
        .setStatus(status(account.status()))
        .addAllRoles(roles(account.roles()))
        .setVersion(account.version())
        .build();
  }

  private static List<RoleAssignment> roles(
      List<ec.gob.sumak.identity.domain.RoleAssignment> assignments) {
    return assignments.stream().map(IdentityMessageMapper::assignment).toList();
  }

  private static RoleAssignment assignment(ec.gob.sumak.identity.domain.RoleAssignment source) {
    var target =
        RoleAssignment.newBuilder()
            .setRole(InstitutionalRole.valueOf(ROLE_PREFIX + source.role().name()))
            .setScope(InstitutionalScope.format(source.scopeType(), source.scopeRef()))
            .setValidFrom(timestamp(source.validFrom()));
    if (source.validUntil() != null) {
      target.setValidUntil(timestamp(source.validUntil()));
    }
    return target.build();
  }

  private static RoleScope roleScope(RoleAssignment source) {
    return new RoleScope(
        role(source.getRole()),
        InstitutionalScope.parse(source.getScope()),
        source.hasValidFrom() ? instant(source.getValidFrom()) : null,
        source.hasValidUntil() ? instant(source.getValidUntil()) : null);
  }

  private static ec.gob.sumak.identity.domain.InstitutionalRole role(InstitutionalRole role) {
    // UNSPECIFIED and unknown values have no domain counterpart, so valueOf rejects them.
    return ec.gob.sumak.identity.domain.InstitutionalRole.valueOf(
        role.name().replace(ROLE_PREFIX, ""));
  }

  private static AccountStatus status(InstitutionalUserStatus status) {
    return AccountStatus.valueOf(status.name().replace(STATUS_PREFIX, ""));
  }

  private static InstitutionalUserStatus status(AccountStatus status) {
    return InstitutionalUserStatus.valueOf(STATUS_PREFIX + status.name());
  }

  private static UUID uuid(String text, String field) {
    var parsed = UUID.fromString(text);
    // fromString also accepts abbreviated groups.
    if (!parsed.toString().equalsIgnoreCase(text)) {
      throw new IllegalArgumentException(field + " must be a UUID");
    }
    return parsed;
  }

  private static Instant instant(Timestamp source) {
    if (source.getSeconds() < MIN_SECONDS
        || source.getSeconds() > MAX_SECONDS
        || source.getNanos() < 0
        || source.getNanos() > 999_999_999) {
      throw new IllegalArgumentException("timestamp is out of range");
    }
    // PostgreSQL keeps microseconds; a replay must return the instant first returned.
    return Instant.ofEpochSecond(source.getSeconds(), source.getNanos())
        .truncatedTo(ChronoUnit.MICROS);
  }

  private static Timestamp timestamp(Instant instant) {
    return Timestamp.newBuilder()
        .setSeconds(instant.getEpochSecond())
        .setNanos(instant.getNano())
        .build();
  }
}
