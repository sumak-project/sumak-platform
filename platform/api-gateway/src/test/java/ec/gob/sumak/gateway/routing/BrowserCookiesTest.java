package ec.gob.sumak.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

class BrowserCookiesTest {
  private static final String LOGIN_COOKIES =
      "AUTH_SESSION_ID=session; KC_RESTART=restart; KEYCLOAK_SESSION=keycloak-session; "
          + "KEYCLOAK_IDENTITY=identity; KC_AUTH_SESSION_HASH=hash; KC_STATE_CHECKER=checker; "
          + "AUTH_SESSION_ID_LEGACY=legacy";

  @Test
  void forwardsOnlyValidLoginCookiesOnQaBrowserRoute() {
    var filter = new RequestHeaderAllowlist(null, qaRoutes());
    var exchange = exchange(HttpMethod.GET, "/realms/sumak-qa/protocol/openid-connect/auth");
    exchange
        .getAttributes()
        .put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route("keycloak-browser"));
    HttpHeaders input = new HttpHeaders();
    input.add(HttpHeaders.COOKIE, LOGIN_COOKIES + "; access_token=secret; unrelated=value");
    input.add(HttpHeaders.COOKIE, "KC_RESTART=second; malformed; AUTH_SESSION_ID=second-session");

    HttpHeaders forwarded = filter.filter(input, exchange);

    assertThat(forwarded.get(HttpHeaders.COOKIE))
        .containsExactly(
            "AUTH_SESSION_ID=session; KC_RESTART=restart; KEYCLOAK_SESSION=keycloak-session; "
                + "KEYCLOAK_IDENTITY=identity; KC_AUTH_SESSION_HASH=hash; KC_STATE_CHECKER=checker; "
                + "AUTH_SESSION_ID_LEGACY=legacy; KC_RESTART=second; "
                + "AUTH_SESSION_ID=second-session");
  }

  @Test
  void neverForwardsAuthorizationOnQaBrowserRoute() {
    var filter = new RequestHeaderAllowlist(null, qaRoutes());
    var exchange = exchange(HttpMethod.GET, "/realms/sumak-qa/protocol/openid-connect/auth");
    exchange
        .getAttributes()
        .put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route("keycloak-browser"));
    HttpHeaders input = cookies();
    input.setBearerAuth("synthetic-secret");

    HttpHeaders forwarded = filter.filter(input, exchange);

    assertThat(forwarded.getFirst(HttpHeaders.AUTHORIZATION)).isNull();
    assertThat(forwarded.getFirst(HttpHeaders.COOKIE)).doesNotContain("synthetic-secret");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/resources/abc123/login/theme/logo.png",
        "/realms/sumak-qa/protocol/openid-connect/token",
        "/graphql"
      })
  void doesNotForwardCookiesOnAssetsTokenOrGraphql(String path) {
    var filter = new RequestHeaderAllowlist(null, qaRoutes());
    var exchange =
        exchange(
            path.equals("/graphql") || path.endsWith("/token") ? HttpMethod.POST : HttpMethod.GET,
            path);
    exchange
        .getAttributes()
        .put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route("keycloak-browser"));
    HttpHeaders input = cookies();

    assertThat(filter.filter(input, exchange).getFirst(HttpHeaders.COOKIE)).isNull();
  }

  @Test
  void doesNotForwardCookiesOutsideQa() {
    var filter =
        new RequestHeaderAllowlist(
            null, new PublicRoutes("", "http://keycloak:8080", "sumak-test", "dev"));
    var exchange = exchange(HttpMethod.GET, "/realms/sumak-test/protocol/openid-connect/auth");
    exchange
        .getAttributes()
        .put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route("keycloak-browser"));

    assertThat(filter.filter(cookies(), exchange).getFirst(HttpHeaders.COOKIE)).isNull();
  }

  @Test
  void rejectsLoginCookieValuesContainingCommas() {
    var filter = new RequestHeaderAllowlist(null, qaRoutes());
    var exchange = exchange(HttpMethod.GET, "/realms/sumak-qa/protocol/openid-connect/auth");
    exchange
        .getAttributes()
        .put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route("keycloak-browser"));
    HttpHeaders input = new HttpHeaders();
    input.set(HttpHeaders.COOKIE, "AUTH_SESSION_ID=valid,forged; KC_RESTART=restart");

    assertThat(filter.filter(input, exchange).getFirst(HttpHeaders.COOKIE))
        .isEqualTo("KC_RESTART=restart");
  }

  @Test
  void doesNotForwardCookiesForAnotherRouteId() {
    var filter = new RequestHeaderAllowlist(null, qaRoutes());
    var exchange = exchange(HttpMethod.GET, "/realms/sumak-qa/protocol/openid-connect/auth");
    exchange
        .getAttributes()
        .put(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR, route("keycloak-token"));

    assertThat(filter.filter(cookies(), exchange).getFirst(HttpHeaders.COOKIE)).isNull();
  }

  private static HttpHeaders cookies() {
    HttpHeaders headers = new HttpHeaders();
    headers.set(HttpHeaders.COOKIE, LOGIN_COOKIES + "; access_token=secret");
    return headers;
  }

  private static PublicRoutes qaRoutes() {
    return new PublicRoutes("", "http://keycloak:8080", "sumak-qa", "qa");
  }

  private static MockServerWebExchange exchange(HttpMethod method, String path) {
    return MockServerWebExchange.from(MockServerHttpRequest.method(method, path));
  }

  private static Route route(String id) {
    return Route.async().id(id).uri("http://keycloak:8080").predicate(exchange -> true).build();
  }
}
