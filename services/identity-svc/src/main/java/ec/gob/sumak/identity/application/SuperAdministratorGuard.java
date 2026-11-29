package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.time.Instant;
import java.util.UUID;

/** Any Super Administrator scope is accepted: no narrower management rule is approved. */
final class SuperAdministratorGuard {
  private SuperAdministratorGuard() {}

  static void require(IdentityAccountRepository accounts, UUID actorAccountId, Instant now) {
    boolean allowed =
        accounts
            .findById(actorAccountId)
            .map(actor -> actor.holdsActiveRole(InstitutionalRole.SUPER_ADMINISTRATOR, now))
            .orElse(false);
    if (!allowed) {
      throw new AuthorizationDeniedException("actor may not administer institutional accounts");
    }
  }
}
