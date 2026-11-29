package ec.gob.sumak.identity.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.OidcIdentityProvider;
import ec.gob.sumak.identity.infrastructure.oidc.UnavailableIdentityProvider;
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
