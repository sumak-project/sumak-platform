package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import java.util.Objects;
import java.util.UUID;

/**
 * {@code linkInstitutionalUser} request. The actor comes from the authenticated principal. Linking
 * creates the account, so the only valid {@code expectedVersion} is 0.
 */
public record LinkInstitutionalUserCommand(
    UUID actorAccountId,
    String issuer,
    String staffSubject,
    InstitutionalRole initialRole,
    InstitutionalScope scope,
    long expectedVersion,
    UUID commandId) {
  private static final int MAX_IDENTITY_LENGTH = 255;

  public LinkInstitutionalUserCommand {
    Objects.requireNonNull(actorAccountId, "actorAccountId");
    requireIdentityText(issuer, "issuer");
    requireIdentityText(staffSubject, "staffSubject");
    Objects.requireNonNull(initialRole, "initialRole");
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(commandId, "commandId");
    if (initialRole == InstitutionalRole.CITIZEN) {
      throw new IllegalArgumentException("CITIZEN cannot be assigned to a staff account");
    }
    if (expectedVersion != 0) {
      throw new IllegalArgumentException("expectedVersion must be 0 when linking");
    }
  }

  private static void requireIdentityText(String value, String name) {
    Objects.requireNonNull(value, name);
    if (value.isBlank() || value.length() > MAX_IDENTITY_LENGTH) {
      throw new IllegalArgumentException(name + " is blank or too long");
    }
  }
}
