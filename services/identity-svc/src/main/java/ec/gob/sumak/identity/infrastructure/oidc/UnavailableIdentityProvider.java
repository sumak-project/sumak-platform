package ec.gob.sumak.identity.infrastructure.oidc;

import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.domain.OidcIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Used while no issuer is configured: every token is rejected. */
public final class UnavailableIdentityProvider implements IdentityProvider {
  private static final Logger LOG = LoggerFactory.getLogger(UnavailableIdentityProvider.class);

  @Override
  public OidcIdentity authenticate(String accessToken) {
    LOG.atWarn()
        .addKeyValue("operation", "identity.oidc.authenticate")
        .addKeyValue("error_code", "OIDC_NOT_CONFIGURED")
        .log("token rejected: no OIDC issuer is configured");
    throw new AuthenticationFailedException(Reason.PROVIDER_UNAVAILABLE);
  }
}
