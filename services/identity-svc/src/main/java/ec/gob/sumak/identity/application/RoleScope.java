package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import java.time.Instant;
import java.util.Objects;

/** One requested assignment. A null {@code validFrom} means "from now". */
public record RoleScope(
    InstitutionalRole role, InstitutionalScope scope, Instant validFrom, Instant validUntil) {
  public RoleScope {
    Objects.requireNonNull(role, "role");
    Objects.requireNonNull(scope, "scope");
  }
}
