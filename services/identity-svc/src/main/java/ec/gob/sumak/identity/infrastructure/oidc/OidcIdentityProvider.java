package ec.gob.sumak.identity.infrastructure.oidc;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.jwk.source.URLBasedJWKSetSource;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.application.port.StaffLoginClaims;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Validates JWT access tokens against the provider key set: signature, allowed algorithm, issuer,
 * audience, expiry, not-before and token type. ID tokens are rejected. Any failure, including an
 * unreachable key set, rejects the token. A key id that is absent from a successfully fetched key
 * set makes the token invalid, also while the rate limit forbids another reload.
 */
public final class OidcIdentityProvider implements IdentityProvider, StaffLoginClaims {
  private static final Logger LOG = LoggerFactory.getLogger(OidcIdentityProvider.class);
  private static final int MAX_TOKEN_LENGTH = 16 * 1024;
  private static final int JWKS_TIMEOUT_MILLIS = 2_000;
  private static final int JWKS_SIZE_LIMIT = 64 * 1024;
  private static final String INVALID = "invalid_token";
  private static final String EXPIRED = "expired_token";

  private final OidcSettings settings;
  private final Clock clock;
  private final TrackedJwkSetSource keySet;
  private final JwtDecoder decoder;

  public OidcIdentityProvider(OidcSettings settings, Clock clock) {
    this.settings = Objects.requireNonNull(settings, "settings");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.keySet = keySet(settings);
    var nimbus = new NimbusJwtDecoder(processor(settings, keySet));
    nimbus.setJwtValidator(this::validate);
    this.decoder = nimbus;
  }

  private static TrackedJwkSetSource keySet(OidcSettings settings) {
    var retriever =
        new DefaultResourceRetriever(JWKS_TIMEOUT_MILLIS, JWKS_TIMEOUT_MILLIS, JWKS_SIZE_LIMIT);
    return new TrackedJwkSetSource(new URLBasedJWKSetSource<>(url(settings.jwksUri()), retriever));
  }

  /** The key set is fetched lazily, cached, and its reload is rate limited by the library. */
  private static DefaultJWTProcessor<SecurityContext> processor(
      OidcSettings settings, TrackedJwkSetSource keySet) {
    var keys = JWKSourceBuilder.create(keySet).build();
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
  public OidcIdentity authenticate(String accessToken) {
    if (accessToken == null || accessToken.isBlank()) {
      throw new AuthenticationFailedException(Reason.MISSING_CREDENTIALS);
    }
    if (accessToken.length() > MAX_TOKEN_LENGTH) {
      throw new AuthenticationFailedException(Reason.INVALID_CREDENTIALS);
    }
    // Causes are dropped on purpose: library messages can quote token content.
    try {
      return new OidcIdentity(settings.issuer(), decoder.decode(accessToken).getSubject());
    } catch (JwtValidationException invalid) {
      boolean onlyExpired =
          invalid.getErrors().stream().allMatch(error -> EXPIRED.equals(error.getErrorCode()));
      throw new AuthenticationFailedException(
          onlyExpired ? Reason.EXPIRED_CREDENTIALS : Reason.INVALID_CREDENTIALS);
    } catch (BadJwtException invalid) {
      throw new AuthenticationFailedException(Reason.INVALID_CREDENTIALS);
    } catch (RuntimeException failure) {
      boolean unknownKey = isUnknownKey(failure);
      if (!unknownKey) {
        // Only the type is logged: library messages can quote token content.
        LOG.atError()
            .addKeyValue("operation", "identity.oidc.authenticate")
            .addKeyValue("error_code", "OIDC_PROVIDER_UNAVAILABLE")
            .log("token validation failed: {}", failure.getClass().getSimpleName());
      }
      throw new AuthenticationFailedException(
          unknownKey ? Reason.INVALID_CREDENTIALS : Reason.PROVIDER_UNAVAILABLE);
    }
  }

  /** Re-validates the token, then reads {@code preferred_username}; never logged. */
  @Override
  public Optional<String> loginName(String accessToken) {
    try {
      var jwt = decoder.decode(accessToken);
      var access = jwt.getClaimAsMap("realm_access");
      if (access == null
          || !(access.get("roles") instanceof java.util.List<?> roles)
          || roles.contains("CITIZEN")
          || !roles.contains("STAFF_DIRECTORY")) {
        LOG.debug("Staff activation skipped: no exclusive directory origin");
        return Optional.empty();
      }
      return Optional.ofNullable(jwt.getClaimAsString("preferred_username"));
    } catch (RuntimeException invalid) {
      return Optional.empty();
    }
  }

  /**
   * The library asks for a reload only when no cached key matches the token. A refused reload means
   * the key is unknown if the latest fetch succeeded; otherwise the provider is unavailable.
   */
  private boolean isUnknownKey(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof RateLimitReachedException) {
        return keySet.lastFetchSucceeded();
      }
    }
    return false;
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
            && (notBefore == null || !notBefore.isAfter(now.plus(settings.clockSkew())))
            && isAccessToken(token);
    if (!valid) {
      return failure(INVALID);
    }
    return token.getExpiresAt().isAfter(now.minus(settings.clockSkew()))
        ? OAuth2TokenValidatorResult.success()
        : failure(EXPIRED);
  }

  /** RFC 9068 header type, or the payload type that Keycloak sets on access tokens. */
  private static boolean isAccessToken(Jwt token) {
    Object header = token.getHeaders().get("typ");
    return "at+jwt".equals(header) || "Bearer".equals(token.getClaims().get("typ"));
  }

  private static OAuth2TokenValidatorResult failure(String code) {
    return OAuth2TokenValidatorResult.failure(new OAuth2Error(code));
  }
}
