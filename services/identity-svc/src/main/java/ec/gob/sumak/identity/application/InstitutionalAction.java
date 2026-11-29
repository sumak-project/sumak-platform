package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.util.Collection;
import java.util.List;

/**
 * Identity management actions declared by the GraphQL contract. No platform action catalog is
 * approved, so only these exist and only the Super Administrator holds them (RF-AUTH-14).
 */
public final class InstitutionalAction {
  private static final List<String> IDENTITY_ADMINISTRATION =
      List.of(
          "identity.users.read",
          "identity.users.link",
          "identity.users.status.write",
          "identity.roles.assign");

  private InstitutionalAction() {}

  static List<String> effectiveFor(Collection<InstitutionalRole> activeRoles) {
    return activeRoles.contains(InstitutionalRole.SUPER_ADMINISTRATOR)
        ? IDENTITY_ADMINISTRATION
        : List.of();
  }
}
