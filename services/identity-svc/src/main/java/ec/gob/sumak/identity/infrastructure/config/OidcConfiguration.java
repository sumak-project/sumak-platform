package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.port.AuthenticationFailureLog;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.infrastructure.oidc.OidcIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.OidcSettings;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProvider;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

/** Binds the identity provider port to the OIDC issuer of the current environment. */
@Configuration(proxyBeanMethods = false)
class OidcConfiguration {

  /** Without issuer, audience and key set every token is rejected; a partial set fails startup. */
  @Bean
  IdentityProvider identityProvider(
      @Value("${sumak.identity.oidc.issuer:}") String issuer,
      @Value("${sumak.identity.oidc.audience:}") String audience,
      @Value("${sumak.identity.oidc.jwks-uri:}") String jwksUri,
      @Value("${sumak.identity.oidc.algorithms:RS256}") String[] algorithms,
      @Value("${sumak.identity.oidc.clock-skew:PT30S}") Duration clockSkew,
      @Value("${sumak.identity.oidc.allow-http-jwks:false}") boolean allowHttpJwks,
      Clock clock) {
    if (Stream.of(issuer, audience, jwksUri).allMatch(String::isBlank)) {
      return new UnavailableIdentityProvider();
    }
    return new OidcIdentityProvider(
        new OidcSettings(
            issuer,
            audience,
            URI.create(jwksUri),
            algorithms(algorithms),
            clockSkew,
            allowHttpJwks),
        clock);
  }

  @Bean
  AuthenticateCallerService authenticateCallerService(
      IdentityProvider provider,
      IdentityAccountRepository accounts,
      IdentityTransaction transactions,
      AuthenticationFailureLog failures) {
    return new AuthenticateCallerService(provider, accounts, transactions, failures);
  }

  private static Set<SignatureAlgorithm> algorithms(String[] names) {
    return Stream.of(names)
        .map(
            name -> {
              var algorithm = SignatureAlgorithm.from(name.trim());
              if (algorithm == null) {
                throw new IllegalArgumentException("unsupported signature algorithm");
              }
              return algorithm;
            })
        .collect(java.util.stream.Collectors.toUnmodifiableSet());
  }
}
