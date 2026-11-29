package ec.gob.sumak.config.application.port;

import java.util.List;

/** Validates an access token and returns the active roles Identity holds for its subject. */
public interface CallerAuthority {

  /**
   * @throws CallerRejectedException if the token or the account is not accepted
   * @throws CallerAuthorityUnavailableException if no decision can be obtained
   */
  List<RoleGrant> activeRoles(String accessToken);
}
