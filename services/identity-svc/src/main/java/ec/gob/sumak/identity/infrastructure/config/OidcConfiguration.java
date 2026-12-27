package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.FirstLoginActivation;
import ec.gob.sumak.identity.application.port.AuthenticationFailureLog;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.infrastructure.oidc.KeycloakAdminSettings;
import ec.gob.sumak.identity.infrastructure.oidc.KeycloakProviderSessions;
import ec.gob.sumak.identity.infrastructure.oidc.OidcIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.OidcSettings;
import ec.gob.sumak.identity.infrastructure.oidc.ResilientKeycloakProvider;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProviderSessions;
import ec.gob.sumak.observability.SumakObservability;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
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

  /** Without an administration client no termination is confirmed; a partial set fails startup. */
  @Bean
  IdentityProviderSessions identityProviderSessions(
      @Value("${sumak.identity.oidc.issuer:}") String issuer,
      @Value("${sumak.identity.oidc.admin.realm-url:}") String realmUrl,
      @Value("${sumak.identity.oidc.admin.token-uri:}") String tokenUri,
      @Value("${sumak.identity.oidc.admin.client-id:}") String clientId,
      @Value("${sumak.identity.oidc.admin.client-secret:}") String clientSecret,
      @Value("${sumak.identity.oidc.admin.allow-http:false}") boolean allowHttp,
      @Value("${sumak.identity.oidc.admin.resilience.sessions-timeout:PT6S}")
          Duration sessionsTimeout,
      @Value("${sumak.identity.oidc.admin.resilience.sessions-attempts:2}") int sessionsAttempts,
      @Value("${sumak.identity.oidc.admin.resilience.create-timeout:PT12S}") Duration createTimeout,
      @Value("${sumak.identity.oidc.admin.resilience.retry-delay:PT0.2S}") Duration retryDelay,
      @Value("${sumak.identity.oidc.admin.resilience.failure-threshold:5}") int failureThreshold,
      @Value("${sumak.identity.oidc.admin.resilience.open-duration:PT30S}") Duration openDuration,
      SumakObservability observability) {
    if (Stream.of(realmUrl, tokenUri, clientId, clientSecret).allMatch(String::isBlank)) {
      return new UnavailableIdentityProviderSessions();
    }
    var keycloak =
        new KeycloakProviderSessions(
            new KeycloakAdminSettings(
                issuer,
                URI.create(realmUrl),
                URI.create(tokenUri),
                clientId,
                clientSecret,
                allowHttp));
    // Decorator: timeout, circuit breaker and idempotent-only retry (SCRUM-355, ADR-0003).
    return new ResilientKeycloakProvider(
        keycloak,
        keycloak,
        new ResilientKeycloakProvider.Settings(
            sessionsTimeout,
            sessionsAttempts,
            createTimeout,
            retryDelay,
            failureThreshold,
            openDuration),
        ResilienceTelemetry.of(observability));
  }

  @Bean
  AuthenticateCallerService authenticateCallerService(
      IdentityProvider provider,
      IdentityAccountRepository accounts,
      IdentityTransaction transactions,
      AuthenticationFailureLog failures,
      ObjectProvider<FirstLoginActivation> firstLogin) {
    return new AuthenticateCallerService(
        provider,
        accounts,
        transactions,
        failures,
        firstLogin.getIfAvailable(() -> (token, identity) -> Optional.empty()));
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
