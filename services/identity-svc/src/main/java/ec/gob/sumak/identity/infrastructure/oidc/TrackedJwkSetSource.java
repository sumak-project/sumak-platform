package ec.gob.sumak.identity.infrastructure.oidc;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSetSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.io.IOException;

/**
 * Records the outcome of the latest key set fetch. It sits below the cache and the rate limit, so
 * only real requests to the provider count.
 */
final class TrackedJwkSetSource implements JWKSetSource<SecurityContext> {
  private final JWKSetSource<SecurityContext> delegate;
  private volatile boolean lastFetchSucceeded;

  TrackedJwkSetSource(JWKSetSource<SecurityContext> delegate) {
    this.delegate = delegate;
  }

  boolean lastFetchSucceeded() {
    return lastFetchSucceeded;
  }

  @Override
  public JWKSet getJWKSet(
      JWKSetCacheRefreshEvaluator refreshEvaluator, long currentTime, SecurityContext context)
      throws KeySourceException {
    boolean succeeded = false;
    try {
      JWKSet keys = delegate.getJWKSet(refreshEvaluator, currentTime, context);
      succeeded = true;
      return keys;
    } finally {
      lastFetchSucceeded = succeeded;
    }
  }

  @Override
  public void close() throws IOException {
    delegate.close();
  }
}
