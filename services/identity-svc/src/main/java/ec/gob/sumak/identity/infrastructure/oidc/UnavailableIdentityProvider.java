package ec.gob.sumak.identity.infrastructure.oidc;

import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.domain.OidcIdentity;

/** Used while no issuer is configured: every token is rejected. */
public final class UnavailableIdentityProvider implements IdentityProvider {
  @Override
  public OidcIdentity authenticate(String accessToken) {
    throw new AuthenticationFailedException(Reason.PROVIDER_UNAVAILABLE);
  }
}
