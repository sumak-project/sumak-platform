package ec.gob.sumak.identity.infrastructure.oidc;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

/**
 * Trust settings of one environment. Only asymmetric signature algorithms can be allowed.
 *
 * @param allowHttpJwks permits a plain HTTP key set, for a provider reachable only inside a cluster
 */
public record OidcSettings(
    String issuer,
    String audience,
    URI jwksUri,
    Set<SignatureAlgorithm> algorithms,
    Duration clockSkew,
    boolean allowHttpJwks) {
  private static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(2);

  public OidcSettings {
    requireText(issuer, "issuer");
    requireText(audience, "audience");
    Objects.requireNonNull(jwksUri, "jwksUri");
    algorithms = Set.copyOf(Objects.requireNonNull(algorithms, "algorithms"));
    Objects.requireNonNull(clockSkew, "clockSkew");
    boolean https = "https".equalsIgnoreCase(jwksUri.getScheme());
    boolean http = "http".equalsIgnoreCase(jwksUri.getScheme());
    if (!(https || http && allowHttpJwks) || jwksUri.getHost() == null) {
      throw new IllegalArgumentException("jwksUri must be an absolute HTTPS URL");
    }
    if (algorithms.isEmpty()) {
      throw new IllegalArgumentException("at least one signature algorithm is required");
    }
    if (clockSkew.isNegative() || clockSkew.compareTo(MAX_CLOCK_SKEW) > 0) {
      throw new IllegalArgumentException("clockSkew must be between 0 and 2 minutes");
    }
  }

  private static void requireText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
  }
}
