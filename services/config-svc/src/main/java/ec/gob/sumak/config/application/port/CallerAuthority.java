package ec.gob.sumak.config.application.port;

/** Validates an access token and returns the account and active roles Identity holds for it. */
public interface CallerAuthority {

  /**
   * @throws CallerRejectedException if the token or the account is not accepted
   * @throws CallerAuthorityUnavailableException if no decision can be obtained
   */
  Caller authenticate(String accessToken);
}
