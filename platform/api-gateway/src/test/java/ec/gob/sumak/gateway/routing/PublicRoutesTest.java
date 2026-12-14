package ec.gob.sumak.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;

class PublicRoutesTest {

  @Test
  void acceptsAbsentAndCompleteSettings() {
    assertThatCode(() -> new PublicRoutes("", "", "")).doesNotThrowAnyException();
    assertThatCode(() -> new PublicRoutes("http://bff-admin:8080", "https://kc/", "sumak-dev"))
        .doesNotThrowAnyException();
    assertThatCode(
            () ->
                new PublicRoutes("http://bff-admin:8080", "http://keycloak:8080", "sumak-qa", "qa"))
        .doesNotThrowAnyException();
    assertThatCode(() -> new PublicRoutes("", "http://keycloak:8080", "sumak-qa", "dev"))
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

  @Test
  void recognizesOnlyConfiguredBrowserOidcOperations() {
    PublicRoutes routes = new PublicRoutes("", "http://keycloak:8080", "sumak-qa", "qa");

    assertThat(
            routes.isBrowserOidc(
                request(HttpMethod.GET, "/realms/sumak-qa/protocol/openid-connect/auth")))
        .isTrue();
    assertThat(
            routes.isBrowserOidc(
                request(HttpMethod.GET, "/realms/sumak-qa/protocol/openid-connect/logout")))
        .isTrue();
    assertThat(
            routes.isBrowserOidc(
                request(HttpMethod.POST, "/realms/sumak-qa/login-actions/authenticate")))
        .isTrue();
    assertThat(routes.isBrowserOidc(request(HttpMethod.GET, "/resources/abc123/login/sumak")))
        .isTrue();
  }

  @Test
  void qaEnvironmentRequiresQaRealmAndEnablesTheExactBrowserSurface() {
    PublicRoutes routes = new PublicRoutes("", "http://keycloak:8080", "sumak-qa", "qa");

    assertThat(
            routes.isBrowserOidc(
                request(HttpMethod.GET, "/realms/sumak-qa/protocol/openid-connect/auth")))
        .isTrue();
    assertThat(
            routes.isBrowserOidc(
                request(HttpMethod.POST, "/realms/sumak-qa/login-actions/authenticate")))
        .isTrue();
    assertThat(
            routes.isBrowserOidc(request(HttpMethod.GET, "/resources/abc123/login/sumak/logo.png")))
        .isTrue();
    assertThat(
            routes.isBrowserOidc(
                request(
                    HttpMethod.GET, "/realms/sumak-qa/protocol/openid-connect/auth?client_id=x")))
        .isTrue();
    assertThat(
            routes.isBrowserOidc(
                request(HttpMethod.GET, "/resources/abc123/login/sumak/logo.png?x=1")))
        .isFalse();
  }

  @Test
  void browserRoutesAreDisabledOutsideQaAndQaRequiresTheQaRealm() {
    PublicRoutes mismatched = new PublicRoutes("", "http://keycloak:8080", "sumak-dev", "qa");
    assertThat(mismatched.qaBrowserEnabled()).isFalse();

    PublicRoutes nonQa = new PublicRoutes("", "http://keycloak:8080", "sumak-test", "dev");
    assertThat(
            nonQa.isBrowserOidc(
                request(HttpMethod.GET, "/realms/sumak-test/protocol/openid-connect/auth")))
        .isFalse();
    assertThat(
            nonQa.isBrowserOidc(
                request(HttpMethod.POST, "/realms/sumak-test/login-actions/authenticate")))
        .isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/realms/sumak-master/protocol/openid-connect/auth",
        "/realms/sumak-other/protocol/openid-connect/logout",
        "/admin/realms",
        "/realms/sumak-qa/admin",
        "/realms/sumak-qa/protocol/openid-connect/token",
        "/resources/abc123/admin"
      })
  void rejectsOtherRealmsAndAdministrativeOrUnapprovedEndpoints(String path) {
    PublicRoutes routes = new PublicRoutes("", "http://keycloak:8080", "sumak-qa", "qa");

    assertThat(routes.isBrowserOidc(request(HttpMethod.GET, path))).isFalse();
    assertThat(routes.isBrowserOidc(request(HttpMethod.POST, path))).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/realms/sumak-qa/../master/protocol/openid-connect/auth",
        "/realms/sumak-qa/%2e%2e/master/protocol/openid-connect/auth",
        "/resources/abc/../../admin",
        "/resources/abc%2f..%2f..%2fadmin",
        "/realms/sumak-qa/protocol/openid-connect/auth/",
        "/resources/abc123/login/../admin"
      })
  void rejectsTraversalAndNonExactOidcPaths(String path) {
    PublicRoutes routes = new PublicRoutes("", "http://keycloak:8080", "sumak-qa", "qa");

    assertThat(routes.isBrowserOidc(request(HttpMethod.GET, path))).isFalse();
  }

  @Test
  void preservesTokenAndGraphqlRoutesOutsideBrowserOidcAllowlist() {
    PublicRoutes routes = new PublicRoutes("", "http://keycloak:8080", "sumak-qa", "qa");

    assertThat(
            routes.isToken(
                request(HttpMethod.POST, "/realms/sumak-qa/protocol/openid-connect/token")))
        .isTrue();
    assertThat(routes.isGraphql(request(HttpMethod.POST, "/graphql"))).isTrue();
    assertThat(
            routes.isBrowserOidc(
                request(HttpMethod.POST, "/realms/sumak-qa/protocol/openid-connect/token")))
        .isFalse();
    assertThat(routes.isBrowserOidc(request(HttpMethod.POST, "/graphql"))).isFalse();
  }

  @Test
  void deeplyNestedAssetPathsAreAllowedOnlyUpToTheLengthLimit() {
    var routes = new PublicRoutes("", "http://keycloak:8080", "sumak-qa", "qa");
    String nested = "/resources/abc123/login/" + "a/".repeat(230);

    assertThat(routes.isBrowserOidc(request(HttpMethod.GET, nested + "logo.png"))).isTrue();
    assertThat(routes.isBrowserOidc(request(HttpMethod.GET, nested))).isFalse();
    assertThat(routes.isBrowserOidc(request(HttpMethod.GET, nested + "a/".repeat(30) + "logo.png")))
        .isFalse();
  }

  private static ServerWebExchange request(HttpMethod method, String path) {
    return MockServerWebExchange.from(
        org.springframework.mock.http.server.reactive.MockServerHttpRequest.method(method, path));
  }
}
