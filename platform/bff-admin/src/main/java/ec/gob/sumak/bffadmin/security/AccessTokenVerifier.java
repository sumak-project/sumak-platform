package ec.gob.sumak.bffadmin.security;

import ec.gob.sumak.bffadmin.ApiError;

/** Accepts or rejects an access token. A rejection is an {@link ApiError}. */
@FunctionalInterface
public interface AccessTokenVerifier {
  void verify(String accessToken);
}
