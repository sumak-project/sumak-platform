package ec.gob.sumak.bffadmin.security;

import ec.gob.sumak.bffadmin.ApiError;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

/** Binds token verification to the OIDC issuer of the current environment. */
@Configuration(proxyBeanMethods = false)
class OidcConfiguration {

  /** Without issuer, audience and key set every token is rejected; a partial set fails startup. */
  @Bean
  AccessTokenVerifier accessTokenVerifier(
      @Value("${sumak.bff-admin.oidc.issuer:}") String issuer,
      @Value("${sumak.bff-admin.oidc.audience:}") String audience,
      @Value("${sumak.bff-admin.oidc.jwks-uri:}") String jwksUri,
      @Value("${sumak.bff-admin.oidc.algorithms:RS256}") String[] algorithms,
      @Value("${sumak.bff-admin.oidc.clock-skew:PT30S}") Duration clockSkew,
      @Value("${sumak.bff-admin.oidc.allow-http-jwks:false}") boolean allowHttpJwks) {
    if (Stream.of(issuer, audience, jwksUri).allMatch(String::isBlank)) {
      return token -> {
        throw new ApiError(ApiError.Code.UNAUTHENTICATED);
      };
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
    return new JwtAccessTokenVerifier(
        new OidcSettings(issuer, audience, URI.create(jwksUri), allowed, clockSkew, allowHttpJwks),
        Clock.systemUTC());
  }
}
