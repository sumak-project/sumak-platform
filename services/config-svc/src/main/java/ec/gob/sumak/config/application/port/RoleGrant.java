package ec.gob.sumak.config.application.port;

import java.util.Objects;

/** One active role of the caller, limited to an institutional scope. */
public record RoleGrant(InstitutionalRole role, String scope) {
  public RoleGrant {
    Objects.requireNonNull(role, "role");
    if (scope == null || scope.isBlank()) {
      throw new IllegalArgumentException("scope must not be blank");
    }
  }
}
