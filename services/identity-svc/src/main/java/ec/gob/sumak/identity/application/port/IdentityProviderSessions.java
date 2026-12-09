package ec.gob.sumak.identity.application.port;

import ec.gob.sumak.identity.domain.OidcIdentity;

/** Session control of the replaceable identity provider (RF-AUTH-17, RF-AUTH-18). */
public interface IdentityProviderSessions {
  /**
   * Ends every provider session of the subject, so its refresh tokens stop working. Repeating the
   * call for a subject without sessions succeeds. Access tokens already issued are not recalled.
   *
   * @throws ProviderSessionTerminationException if termination cannot be confirmed
   */
  void terminateSessions(OidcIdentity identity);
}
