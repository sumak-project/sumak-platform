package ec.gob.sumak.identity.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class IdentityAccount {
  /** Version of a newly created account; event contracts require aggregate versions from 1. */
  public static final long INITIAL_VERSION = 1;

  private final UUID id;
  private OidcIdentity oidcIdentity;
  private final IdentityChannel channel;
  private final List<RoleAssignment> assignments;
  private AccountStatus status;
  private long version;

  private IdentityAccount(
      UUID id,
      OidcIdentity oidcIdentity,
      IdentityChannel channel,
      AccountStatus status,
      long version,
      List<RoleAssignment> assignments) {
    this.id = Objects.requireNonNull(id, "id");
    this.status = Objects.requireNonNull(status, "status");
    if (status != AccountStatus.PRE_REGISTERED) {
      // Only a pre-registered account may lack an OIDC identity.
      Objects.requireNonNull(oidcIdentity, "oidcIdentity");
    }
    this.oidcIdentity = oidcIdentity;
    this.channel = Objects.requireNonNull(channel, "channel");
    if (version < 0) {
      throw new IllegalArgumentException("version must not be negative");
    }
    this.version = version;
    this.assignments = new ArrayList<>(Objects.requireNonNull(assignments, "assignments"));
  }

  public static IdentityAccount linkInstitutional(UUID id, OidcIdentity identity) {
    return new IdentityAccount(
        id, identity, IdentityChannel.STAFF, AccountStatus.PENDING, INITIAL_VERSION, List.of());
  }

  /** A pending staff account that already records the role it will hold once activated. */
  public static IdentityAccount linkInstitutional(
      UUID id, OidcIdentity identity, RoleAssignment initial) {
    Objects.requireNonNull(initial, "initial");
    if (initial.role() == InstitutionalRole.CITIZEN) {
      throw new IllegalArgumentException("CITIZEN cannot be assigned to a staff account");
    }
    if (initial.revokedAt() != null) {
      throw new IllegalArgumentException("a new assignment cannot be revoked");
    }
    return new IdentityAccount(
        id,
        identity,
        IdentityChannel.STAFF,
        AccountStatus.PENDING,
        INITIAL_VERSION,
        List.of(initial));
  }

  /** A staff account imported from the institutional registry; it cannot authenticate yet. */
  public static IdentityAccount preRegister(UUID id) {
    return new IdentityAccount(
        id, null, IdentityChannel.STAFF, AccountStatus.PRE_REGISTERED, INITIAL_VERSION, List.of());
  }

  public static IdentityAccount restore(
      UUID id,
      OidcIdentity identity,
      IdentityChannel channel,
      AccountStatus status,
      long version,
      List<RoleAssignment> assignments) {
    return new IdentityAccount(id, identity, channel, status, version, assignments);
  }

  public void activate() {
    ensureStatus(AccountStatus.PENDING, "only a pending account can be activated");
    status = AccountStatus.ACTIVE;
    version++;
  }

  /**
   * The first successful login of a pre-registered account binds its OIDC subject and activates it.
   * Roles are granted afterwards by an administrator.
   */
  public void activateAtFirstLogin(OidcIdentity identity) {
    Objects.requireNonNull(identity, "identity");
    ensureStatus(
        AccountStatus.PRE_REGISTERED, "only a pre-registered account can activate at first login");
    oidcIdentity = identity;
    status = AccountStatus.ACTIVE;
    version++;
  }

  public void suspend() {
    ensureStatus(AccountStatus.ACTIVE, "only an active account can be suspended");
    status = AccountStatus.SUSPENDED;
    version++;
  }

  public void reactivate() {
    ensureStatus(AccountStatus.SUSPENDED, "only a suspended account can be reactivated");
    status = AccountStatus.ACTIVE;
    version++;
  }

  public void assign(RoleAssignment assignment, Instant now) {
    Objects.requireNonNull(assignment, "assignment");
    Objects.requireNonNull(now, "now");
    ensureActive();
    boolean duplicate =
        assignments.stream()
            .filter(existing -> existing.isActiveAt(now))
            .anyMatch(
                existing ->
                    existing.role() == assignment.role()
                        && existing.scopeType().equals(assignment.scopeType())
                        && existing.scopeRef().equals(assignment.scopeRef()));
    if (duplicate) {
      throw new IllegalStateException("an active assignment already exists for role and scope");
    }
    assignments.add(assignment);
    version++;
  }

  public void revokeAssignment(UUID assignmentId, Instant occurredAt) {
    Objects.requireNonNull(assignmentId, "assignmentId");
    Objects.requireNonNull(occurredAt, "occurredAt");
    for (int index = 0; index < assignments.size(); index++) {
      var assignment = assignments.get(index);
      if (assignment.id().equals(assignmentId)) {
        var revoked = assignment.revoke(occurredAt);
        if (revoked != assignment) {
          assignments.set(index, revoked);
          version++;
        }
        return;
      }
    }
    throw new IllegalArgumentException("role assignment does not belong to account");
  }

  /**
   * Replaces every unrevoked assignment with the requested set in a single version step. An empty
   * set revokes all roles. No incompatible-role policy is approved, so none is applied.
   */
  public void replaceAssignments(List<RoleAssignment> requested, Instant now) {
    Objects.requireNonNull(requested, "requested");
    Objects.requireNonNull(now, "now");
    ensureActive();
    if (channel != IdentityChannel.STAFF) {
      throw new IllegalStateException("institutional roles require a staff account");
    }
    var keys = new HashSet<String>();
    for (var assignment : requested) {
      if (assignment.role() == InstitutionalRole.CITIZEN) {
        throw new IllegalArgumentException("CITIZEN cannot be assigned to a staff account");
      }
      if (assignment.validUntil() != null && !assignment.validUntil().isAfter(now)) {
        throw new IllegalArgumentException("assignment period has already ended");
      }
      if (assignment.revokedAt() != null) {
        throw new IllegalArgumentException("a new assignment cannot be revoked");
      }
      if (!keys.add(
          assignment.role() + "|" + assignment.scopeType() + "|" + assignment.scopeRef())) {
        throw new IllegalArgumentException("duplicate role and scope in request");
      }
    }
    // A not yet started assignment is revoked as of its start, which revoke() requires.
    assignments.replaceAll(
        existing ->
            existing.revoke(now.isBefore(existing.validFrom()) ? existing.validFrom() : now));
    assignments.addAll(requested);
    version++;
  }

  /** Assignments in force at the given instant; none unless the account is active. */
  public List<RoleAssignment> activeAssignments(Instant now) {
    return status == AccountStatus.ACTIVE
        ? assignments.stream().filter(assignment -> assignment.isActiveAt(now)).toList()
        : List.of();
  }

  public boolean isAuthorized(
      InstitutionalRole role, String scopeType, String scopeRef, Instant now) {
    if (status != AccountStatus.ACTIVE) {
      return false;
    }
    return assignments.stream()
        .anyMatch(
            assignment ->
                assignment.role() == role
                    && assignment.scopeType().equals(scopeType)
                    && assignment.scopeRef().equals(scopeRef)
                    && assignment.isActiveAt(now));
  }

  /** True when this account is active and holds the role in any scope at the given instant. */
  public boolean holdsActiveRole(InstitutionalRole role, Instant now) {
    return status == AccountStatus.ACTIVE
        && assignments.stream()
            .anyMatch(assignment -> assignment.role() == role && assignment.isActiveAt(now));
  }

  private void ensureActive() {
    ensureStatus(AccountStatus.ACTIVE, "account must be active");
  }

  private void ensureStatus(AccountStatus required, String message) {
    if (status != required) {
      throw new IllegalStateException(message + " (status is " + status + ")");
    }
  }

  public UUID id() {
    return id;
  }

  /** The OIDC identity; a pre-registered account has none, so check {@link #hasOidcIdentity()}. */
  public OidcIdentity oidcIdentity() {
    if (oidcIdentity == null) {
      throw new IllegalStateException("account has no OIDC identity yet");
    }
    return oidcIdentity;
  }

  public boolean hasOidcIdentity() {
    return oidcIdentity != null;
  }

  public IdentityChannel channel() {
    return channel;
  }

  public AccountStatus status() {
    return status;
  }

  public long version() {
    return version;
  }

  public List<RoleAssignment> assignments() {
    return Collections.unmodifiableList(assignments);
  }
}
