package ec.gob.sumak.identity.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Replacement of an account's roles. {@code actorAccountId} must come from the authenticated
 * principal, never from client input. An empty list revokes every role.
 */
public record AssignInstitutionalRolesCommand(
    UUID actorAccountId,
    UUID targetAccountId,
    List<RoleScope> assignments,
    long expectedVersion,
    UUID commandId) {

  public static final int MAX_ASSIGNMENTS = 50;

  public AssignInstitutionalRolesCommand {
    Objects.requireNonNull(actorAccountId, "actorAccountId");
    Objects.requireNonNull(targetAccountId, "targetAccountId");
    assignments = List.copyOf(Objects.requireNonNull(assignments, "assignments"));
    Objects.requireNonNull(commandId, "commandId");
    if (assignments.size() > MAX_ASSIGNMENTS) {
      throw new IllegalArgumentException("at most " + MAX_ASSIGNMENTS + " assignments");
    }
    if (expectedVersion < 0) {
      throw new IllegalArgumentException("expectedVersion must not be negative");
    }
  }
}
