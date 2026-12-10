package ec.gob.sumak.gateway.config;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class OidcConfigurationTest {
  private static final String JWKS = "https://issuer.example/jwks";

  @Test
  void rejectsPartialOrUnsafeSettings() {
    rejects("issuer", "", JWKS, "RS256", Duration.ZERO);
    rejects("issuer", "audience", "http://keycloak:8080/jwks", "RS256", Duration.ZERO);
    rejects("issuer", "audience", JWKS, "HS256", Duration.ZERO);
    rejects("issuer", "audience", JWKS, "none", Duration.ZERO);
    rejects("issuer", "audience", JWKS, "RS256", Duration.ofMinutes(3));
  }

  private static void rejects(
      String issuer, String audience, String jwks, String algorithm, Duration skew) {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new OidcConfiguration()
                    .jwtDecoder(issuer, audience, jwks, new String[] {algorithm}, skew, false));
  }
}
