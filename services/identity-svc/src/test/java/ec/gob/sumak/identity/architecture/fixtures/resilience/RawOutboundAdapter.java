package ec.gob.sumak.identity.architecture.fixtures.resilience;

import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.net.http.HttpClient;

/** Violating fixture: an outbound HTTP adapter with no resilience decorator around it. */
public final class RawOutboundAdapter implements IdentityProviderSessions {
  private final HttpClient http = HttpClient.newHttpClient();

  @Override
  public void terminateSessions(OidcIdentity identity) {
    http.version();
  }
}
