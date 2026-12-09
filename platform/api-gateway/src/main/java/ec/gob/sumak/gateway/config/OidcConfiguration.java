package ec.gob.sumak.gateway.config;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/**
 * Access-token verification of the current environment, with the same rules as bff-admin:
 * signature, allowed asymmetric algorithm, issuer, audience, subject, expiry, not-before and
 * access-token type.
 */
@Configuration(proxyBeanMethods = false)
class OidcConfiguration {
  private static final Duration JWKS_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(2);

  /** Without issuer, audience and key set every token is rejected; a partial set fails startup. */
  @Bean
  ReactiveJwtDecoder jwtDecoder(
      @Value("${sumak.gateway.oidc.issuer:}") String issuer,
      @Value("${sumak.gateway.oidc.audience:}") String audience,
      @Value("${sumak.gateway.oidc.jwks-uri:}") String jwksUri,
      @Value("${sumak.gateway.oidc.algorithms:RS256}") String[] algorithms,
      @Value("${sumak.gateway.oidc.clock-skew:PT30S}") Duration clockSkew,
      @Value("${sumak.gateway.oidc.allow-http-jwks:false}") boolean allowHttpJwks) {
    if (Stream.of(issuer, audience, jwksUri).allMatch(String::isBlank)) {
      return token -> Mono.error(new BadJwtException("token verification is not configured"));
    }
    if (Stream.of(issuer, audience, jwksUri).anyMatch(String::isBlank)) {
      throw new IllegalArgumentException("issuer, audience and jwks-uri must be set together");
    }
    URI keys = URI.create(jwksUri);
    boolean https = "https".equalsIgnoreCase(keys.getScheme());
    boolean http = "http".equalsIgnoreCase(keys.getScheme());
    if (!(https || http && allowHttpJwks) || keys.getHost() == null) {
      throw new IllegalArgumentException("jwks-uri must be an absolute HTTPS URL");
    }
    if (clockSkew.isNegative() || clockSkew.compareTo(MAX_CLOCK_SKEW) > 0) {
      throw new IllegalArgumentException("clock-skew must be between 0 and 2 minutes");
    }
    var allowed =
        Stream.of(algorithms)
            .map(
                name -> {
                  var algorithm = SignatureAlgorithm.from(name.trim());
                  if (algorithm == null) {
                    throw new IllegalArgumentException("unsupported signature algorithm");
                  }
                  return algorithm;
                })
            .collect(Collectors.toUnmodifiableSet());
    if (allowed.isEmpty()) {
      throw new IllegalArgumentException("at least one signature algorithm is required");
    }
    var client =
        WebClient.builder()
            .clientConnector(
                new ReactorClientHttpConnector(HttpClient.create().responseTimeout(JWKS_TIMEOUT)))
            .build();
    var decoder =
        NimbusReactiveJwtDecoder.withJwkSetUri(jwksUri)
            .jwsAlgorithms(set -> set.addAll(allowed))
            .webClient(client)
            // The token type is checked by the validator, which also accepts at+jwt.
            .validateType(false)
            .build();
    decoder.setJwtValidator(accessToken(issuer, audience, clockSkew, Clock.systemUTC()));
    // An unreadable key set also rejects the token, as a service failure instead of a bad token.
    return token ->
        decoder
            .decode(token)
            .onErrorMap(
                failure -> !(failure instanceof JwtException),
                failure -> new JwtException("key set unavailable", failure));
  }

  private static OAuth2TokenValidator<Jwt> accessToken(
      String issuer, String audience, Duration clockSkew, Clock clock) {
    return token -> {
      Instant now = clock.instant();
      Instant notBefore = token.getNotBefore();
      // RFC 9068 header type, or the payload type that Keycloak sets on access tokens.
      boolean accessType =
          "at+jwt".equals(token.getHeaders().get("typ"))
              || "Bearer".equals(token.getClaims().get("typ"));
      boolean valid =
          issuer.equals(token.getClaimAsString("iss"))
              && token.getAudience() != null
              && token.getAudience().contains(audience)
              && token.getSubject() != null
              && !token.getSubject().isBlank()
              && token.getExpiresAt() != null
              && token.getExpiresAt().isAfter(now.minus(clockSkew))
              && (notBefore == null || !notBefore.isAfter(now.plus(clockSkew)))
              && accessType;
      return valid
          ? OAuth2TokenValidatorResult.success()
          : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    };
  }
}
