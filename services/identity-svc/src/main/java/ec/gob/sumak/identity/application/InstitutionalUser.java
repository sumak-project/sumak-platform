package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.util.List;
import java.util.UUID;

public record InstitutionalUser(
    UUID accountRef, AccountStatus status, List<RoleAssignment> roles, long version) {
  public InstitutionalUser {
    roles = List.copyOf(roles);
  }
}
