package ec.gob.sumak.gateway.routing;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublicRoutesTest {

  @Test
  void acceptsAbsentAndCompleteSettings() {
    assertThatCode(() -> new PublicRoutes("", "", "")).doesNotThrowAnyException();
    assertThatCode(() -> new PublicRoutes("http://bff-admin:8080", "https://kc/", "sumak-dev"))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(strings = {"master", "MASTER", "..", "a/b", "a%2f", "a;b"})
  void rejectsUnsafeRealms(String realm) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PublicRoutes("", "http://keycloak:8080", realm));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "bff-admin:8080",
        "lb://bff-admin",
        "http://bff-admin/base",
        "http://user@bff-admin",
        "http://bff-admin?a=b"
      })
  void rejectsUpstreamsThatAreNotAnHttpOrigin(String uri) {
    assertThatIllegalArgumentException().isThrownBy(() -> new PublicRoutes(uri, "", ""));
  }

  @Test
  void requiresKeycloakUriAndRealmTogether() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new PublicRoutes("", "http://keycloak:8080", ""));
    assertThatIllegalArgumentException().isThrownBy(() -> new PublicRoutes("", "", "sumak-dev"));
  }
}
