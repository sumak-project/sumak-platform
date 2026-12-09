package ec.gob.sumak.bffadmin.security;

import ec.gob.sumak.bffadmin.ApiError;
import java.util.Map;

/** Accepts or rejects an access token. A rejection is an {@link ApiError}. */
@FunctionalInterface
public interface AccessTokenVerifier {
  /** Returns the claims of the accepted token; they are as trustworthy as the verification. */
  Map<String, Object> verify(String accessToken);
}
