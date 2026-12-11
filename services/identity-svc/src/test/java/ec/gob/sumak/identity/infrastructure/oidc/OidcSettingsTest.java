package ec.gob.sumak.identity.infrastructure.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

class OidcSettingsTest {
  private static final String ISSUER = "https://issuer.example/realms/synthetic";
  private static final URI JWKS = URI.create("https://issuer.example/jwks");
  private static final Set<SignatureAlgorithm> RS256 = Set.of(SignatureAlgorithm.RS256);
  private static final Duration SKEW = Duration.ofSeconds(30);

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void requiresIssuerAndAudience(String blank) {
    assertThatThrownBy(() -> new OidcSettings(blank, "aud", JWKS, RS256, SKEW, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("issuer");
    assertThatThrownBy(() -> new OidcSettings(ISSUER, blank, JWKS, RS256, SKEW, false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("audience");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://issuer.example/jwks",
        "file:///tmp/synthetic-jwks",
        "ftp://issuer.example/jwks",
        "/relative/jwks",
        "issuer.example/jwks",
        "https:///jwks"
      })
  void rejectsKeySetsThatAreNotAbsoluteHttps(String uri) {
    assertThatThrownBy(() -> settings(URI.create(uri), false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("jwksUri");
  }

  @Test
  void httpIsPermittedOnlyByTheExplicitFlagAndNeverOtherSchemes() {
    assertThat(settings(URI.create("HTTP://keycloak.synthetic.svc/jwks"), true)).isNotNull();
    assertThat(settings(URI.create("HTTPS://issuer.example/jwks"), false)).isNotNull();
    assertThatThrownBy(() -> settings(URI.create("file://host/jwks"), true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> settings(URI.create("http:///jwks"), true))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void requiresAtLeastOneAlgorithmAndCopiesTheAllowlist() {
    assertThatThrownBy(() -> new OidcSettings(ISSUER, "aud", JWKS, Set.of(), SKEW, false))
        .isInstanceOf(IllegalArgumentException.class);

    var mutable = new HashSet<>(RS256);
    var settings = new OidcSettings(ISSUER, "aud", JWKS, mutable, SKEW, false);
    mutable.add(SignatureAlgorithm.RS512);

    assertThat(settings.algorithms()).containsExactly(SignatureAlgorithm.RS256);
    assertThatThrownBy(() -> settings.algorithms().add(SignatureAlgorithm.RS384))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"PT0S", "PT2M"})
  void acceptsClockSkewWithinTwoMinutes(String skew) {
    assertThat(
            new OidcSettings(ISSUER, "aud", JWKS, RS256, Duration.parse(skew), false).clockSkew())
        .isEqualTo(Duration.parse(skew));
  }

  @ParameterizedTest
  @ValueSource(strings = {"PT-1S", "PT2M0.001S", "PT1H"})
  void rejectsClockSkewOutsideTheLimit(String skew) {
    assertThatThrownBy(
            () -> new OidcSettings(ISSUER, "aud", JWKS, RS256, Duration.parse(skew), false))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("clockSkew");
  }

  private static OidcSettings settings(URI jwks, boolean allowHttp) {
    return new OidcSettings(ISSUER, "aud", jwks, RS256, SKEW, allowHttp);
  }
}
