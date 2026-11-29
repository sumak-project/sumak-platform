package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.RoleAssignment;
import java.util.List;
import java.util.UUID;

public record AdminIdentity(
    UUID accountRef,
    List<RoleAssignment> roles,
    List<String> effectiveActions,
    List<String> scopes,
    long version) {
  public AdminIdentity {
    roles = List.copyOf(roles);
    effectiveActions = List.copyOf(effectiveActions);
    scopes = List.copyOf(scopes);
  }
}
