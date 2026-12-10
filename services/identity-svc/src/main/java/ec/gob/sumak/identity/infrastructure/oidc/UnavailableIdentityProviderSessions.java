package ec.gob.sumak.identity.infrastructure.oidc;

import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.OidcIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Used while no administration client is configured: termination is never confirmed. */
public final class UnavailableIdentityProviderSessions implements IdentityProviderSessions {
  private static final Logger LOG =
      LoggerFactory.getLogger(UnavailableIdentityProviderSessions.class);

  @Override
  public void terminateSessions(OidcIdentity identity) {
    LOG.atWarn()
        .addKeyValue("operation", "identity.oidc.terminate_sessions")
        .addKeyValue("error_code", "OIDC_ADMIN_NOT_CONFIGURED")
        .log("session termination refused: no administration client is configured");
    throw new ProviderSessionTerminationException();
  }
}
