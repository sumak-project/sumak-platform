package ec.gob.sumak.identity.application.port;

import ec.gob.sumak.identity.domain.OidcIdentity;

/** Replaceable identity provider (RF-AUTH-18). */
public interface IdentityProvider {
  /**
   * Validates an access token and returns the provider subject it was issued to. Roles and other
   * token claims grant nothing.
   *
   * @throws AuthenticationFailedException if the token cannot be fully validated
   */
  OidcIdentity authenticate(String accessToken);
}
