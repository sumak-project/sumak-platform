package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.util.List;
import java.util.UUID;

/** {@code roles} are the unrevoked assignments recorded on the account. */
public record InstitutionalUserStatusResult(
    UUID accountRef, AccountStatus status, List<RoleAssignment> roles, long version) {
  public InstitutionalUserStatusResult {
    roles = List.copyOf(roles);
  }
}
