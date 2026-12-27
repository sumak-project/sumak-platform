package ec.gob.sumak.identity.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.CitizenProvider;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.infrastructure.oidc.OidcIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.ResilientKeycloakProvider;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProviderSessions;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class OidcConfigurationTest {
  private static final String ISSUER = "https://issuer.example/realms/synthetic";
  private static final String AUDIENCE = "identity-svc-synthetic";
  private static final String JWKS = "https://issuer.example/jwks";
  private static final String REALM = "https://issuer.example/admin/realms/synthetic";
  private static final String TOKEN_URI = "https://issuer.example/token";

  @ParameterizedTest
  @ValueSource(strings = {"", "  "})
  void allBlankSettingsBindTheUnavailableProvider(String blank) {
    assertThat(provider(blank, blank, blank, "RS256"))
        .isInstanceOf(UnavailableIdentityProvider.class);
  }

  @Test
  void completeSettingsBindTheOidcProviderWithoutContactingTheIssuer() {
    assertThat(provider(ISSUER, AUDIENCE, JWKS, "RS256", " ES256 ", "PS512"))
        .isInstanceOf(OidcIdentityProvider.class);
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "-",
      value = {"set,-,-", "-,set,-", "-,-,set", "set,set,-", "set,-,set", "-,set,set"})
  void partialSettingsFailStartup(String issuer, String audience, String jwks) {
    assertThatThrownBy(
            () ->
                provider(
                    issuer == null ? "" : ISSUER,
                    audience == null ? "" : AUDIENCE,
                    jwks == null ? "" : JWKS,
                    "RS256"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"HS256", "HS384", "HS512", "none", "rs256", "synthetic", ""})
  void unsupportedAlgorithmFailsStartup(String algorithm) {
    assertThatThrownBy(() -> provider(ISSUER, AUDIENCE, JWKS, "RS256", algorithm))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("unsupported signature algorithm");
  }

  @Test
  void emptyAlgorithmListFailsStartup() {
    assertThatThrownBy(() -> provider(ISSUER, AUDIENCE, JWKS))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void plainHttpKeySetFailsStartupUnlessExplicitlyAllowed() {
    String http = "http://keycloak.synthetic.svc/jwks";

    assertThatThrownBy(() -> provider(ISSUER, AUDIENCE, http, "RS256"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(
            new OidcConfiguration()
                .identityProvider(
                    ISSUER,
                    AUDIENCE,
                    http,
                    new String[] {"RS256"},
                    Duration.ofSeconds(30),
                    true,
                    Clock.systemUTC()))
        .isInstanceOf(OidcIdentityProvider.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "  "})
  void blankAdministrationClientBindsSessionsThatNeverConfirm(String blank) {
    var sessions = sessions(ISSUER, blank, blank, blank, blank);

    assertThat(sessions).isInstanceOf(UnavailableIdentityProviderSessions.class);
    assertThatThrownBy(
            () -> sessions.terminateSessions(new OidcIdentity(ISSUER, "synthetic-subject")))
        .isInstanceOf(ProviderSessionTerminationException.class)
        .hasNoCause();
  }

  @Test
  void completeAdministrationClientBindsKeycloakSessions() {
    assertThat(sessions(ISSUER, REALM, TOKEN_URI, "synthetic-client", "synthetic-secret"))
        .isInstanceOf(ResilientKeycloakProvider.class)
        .isInstanceOf(CitizenProvider.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14})
  void partialAdministrationClientFailsStartup(int present) {
    assertThatThrownBy(
            () ->
                sessions(
                    ISSUER,
                    (present & 1) == 0 ? "" : REALM,
                    (present & 2) == 0 ? "" : TOKEN_URI,
                    (present & 4) == 0 ? "" : "synthetic-client",
                    (present & 8) == 0 ? "" : "synthetic-secret"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void administrationClientWithoutAnIssuerFailsStartup() {
    assertThatThrownBy(() -> sessions("", REALM, TOKEN_URI, "synthetic-client", "synthetic-secret"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static IdentityProviderSessions sessions(
      String issuer, String realmUrl, String tokenUri, String clientId, String clientSecret) {
    return new OidcConfiguration()
        .identityProviderSessions(
            issuer,
            realmUrl,
            tokenUri,
            clientId,
            clientSecret,
            false,
            java.time.Duration.ofSeconds(6),
            2,
            java.time.Duration.ofSeconds(12),
            java.time.Duration.ofMillis(200),
            5,
            java.time.Duration.ofSeconds(30),
            null);
  }

  private static IdentityProvider provider(
      String issuer, String audience, String jwksUri, String... algorithms) {
    return new OidcConfiguration()
        .identityProvider(
            issuer,
            audience,
            jwksUri,
            algorithms,
            Duration.ofSeconds(30),
            false,
            Clock.systemUTC());
  }
}
