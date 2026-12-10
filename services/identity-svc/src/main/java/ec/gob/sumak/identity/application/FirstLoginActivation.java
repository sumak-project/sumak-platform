package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.OidcIdentity;
import java.util.Optional;

/** Turns the first valid login of a known staff member into an active account. */
public interface FirstLoginActivation {
  /** The activated caller, or empty when the login does not belong to a pre-registered account. */
  Optional<AuthenticatedCaller> activate(String accessToken, OidcIdentity identity);
}
