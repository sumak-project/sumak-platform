package ec.gob.sumak.identity.infrastructure.oidc;

import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.OidcIdentity;

/** Used while no administration client is configured: termination is never confirmed. */
public final class UnavailableIdentityProviderSessions implements IdentityProviderSessions {
  @Override
  public void terminateSessions(OidcIdentity identity) {
    throw new ProviderSessionTerminationException();
  }
}
