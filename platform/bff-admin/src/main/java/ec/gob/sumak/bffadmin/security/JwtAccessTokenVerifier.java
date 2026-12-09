package ec.gob.sumak.bffadmin.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import ec.gob.sumak.bffadmin.ApiError;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Validates JWT access tokens against the provider key set: signature, allowed algorithm, issuer,
 * audience, expiry, not-before and token type. ID tokens are rejected. Any failure, including an
 * unreachable key set, rejects the token. Blocking: the key set may be fetched during a call.
 */
final class JwtAccessTokenVerifier implements AccessTokenVerifier {
  private static final int MAX_TOKEN_LENGTH = 16 * 1024;
  private static final int JWKS_TIMEOUT_MILLIS = 2_000;
  private static final int JWKS_SIZE_LIMIT = 64 * 1024;

  private final OidcSettings settings;
  private final Clock clock;
  private final JwtDecoder decoder;

  JwtAccessTokenVerifier(OidcSettings settings, Clock clock) {
    this.settings = settings;
    this.clock = clock;
    var nimbus = new NimbusJwtDecoder(processor(settings));
    nimbus.setJwtValidator(this::validate);
    this.decoder = nimbus;
  }

  /** The key set is fetched lazily, cached, and its reload is rate limited by the library. */
  private static DefaultJWTProcessor<SecurityContext> processor(OidcSettings settings) {
    var retriever =
        new DefaultResourceRetriever(JWKS_TIMEOUT_MILLIS, JWKS_TIMEOUT_MILLIS, JWKS_SIZE_LIMIT);
    var keys = JWKSourceBuilder.<SecurityContext>create(url(settings.jwksUri()), retriever).build();
    var algorithms =
        settings.algorithms().stream()
            .map(algorithm -> JWSAlgorithm.parse(algorithm.getName()))
            .collect(Collectors.toUnmodifiableSet());
    var processor = new DefaultJWTProcessor<SecurityContext>();
    processor.setJWSKeySelector(new JWSVerificationKeySelector<>(algorithms, keys));
    // Token type and claims are checked by validate().
    processor.setJWSTypeVerifier((type, context) -> {});
    processor.setJWTClaimsSetVerifier((claims, context) -> {});
    return processor;
  }

  private static URL url(URI uri) {
    try {
      return uri.toURL();
    } catch (MalformedURLException invalid) {
      throw new IllegalArgumentException("jwksUri is not a URL", invalid);
    }
  }

  @Override
  public Map<String, Object> verify(String accessToken) {
    if (accessToken == null || accessToken.isBlank() || accessToken.length() > MAX_TOKEN_LENGTH) {
      throw new ApiError(ApiError.Code.UNAUTHENTICATED);
    }
    // Causes are dropped on purpose: library messages can quote token content.
    try {
      return decoder.decode(accessToken).getClaims();
    } catch (BadJwtException invalid) {
      throw new ApiError(ApiError.Code.UNAUTHENTICATED);
    } catch (RuntimeException unavailable) {
      throw new ApiError(ApiError.Code.UNAVAILABLE);
    }
  }

  private OAuth2TokenValidatorResult validate(Jwt token) {
    Instant now = clock.instant();
    Instant notBefore = token.getNotBefore();
    boolean valid =
        settings.issuer().equals(token.getClaimAsString("iss"))
            && token.getAudience() != null
            && token.getAudience().contains(settings.audience())
            && token.getSubject() != null
            && !token.getSubject().isBlank()
            && token.getExpiresAt() != null
            && token.getExpiresAt().isAfter(now.minus(settings.clockSkew()))
            && (notBefore == null || !notBefore.isAfter(now.plus(settings.clockSkew())))
            && isAccessToken(token);
    return valid
        ? OAuth2TokenValidatorResult.success()
        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
  }

  /** RFC 9068 header type, or the payload type that Keycloak sets on access tokens. */
  private static boolean isAccessToken(Jwt token) {
    Object header = token.getHeaders().get("typ");
    return "at+jwt".equals(header) || "Bearer".equals(token.getClaims().get("typ"));
  }
}
