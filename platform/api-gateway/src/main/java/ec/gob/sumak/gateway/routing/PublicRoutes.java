package ec.gob.sumak.gateway.routing;

import java.net.URI;
import java.util.regex.Pattern;
import org.springframework.http.HttpMethod;
import org.springframework.web.server.ServerWebExchange;

/**
 * The complete public surface. A request matches only if method and raw (still encoded) path are
 * equal to a configured operation. Only QA browser operations accept queries. No decoding, trailing
 * slash or path parameter can widen it. Security and routing share these checks.
 */
public final class PublicRoutes {
  private static final String GRAPHQL_PATH = "/graphql";
  private static final Pattern REALM = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
  private static final String ADMIN_REALM = "master";

  private final URI bffAdmin;
  private final URI keycloak;
  private final String tokenPath;
  private final String browserRealm;
  private static final Pattern LOGIN_ASSET =
      Pattern.compile(
          "/resources/[A-Za-z0-9_-]+/(?:login|common)/(?:[A-Za-z0-9_@-][A-Za-z0-9_.@-]*+/)*+[A-Za-z0-9_-][A-Za-z0-9_.-]*");

  /**
   * Blank values leave the operation without a route. The Keycloak URI and realm go together.
   *
   * @throws IllegalArgumentException for an unusable upstream or realm
   */
  public PublicRoutes(String bffAdminUri, String keycloakUri, String realm) {
    this(bffAdminUri, keycloakUri, realm, "");
  }

  public PublicRoutes(String bffAdminUri, String keycloakUri, String realm, String environment) {
    this.bffAdmin = bffAdminUri.isBlank() ? null : upstream(bffAdminUri, "bff-admin");
    if (keycloakUri.isBlank() != realm.isBlank()) {
      throw new IllegalArgumentException("Keycloak URI and realm must be set together");
    }
    if (keycloakUri.isBlank()) {
      this.keycloak = null;
      this.tokenPath = null;
      this.browserRealm = null;
    } else {
      if (!REALM.matcher(realm).matches() || ADMIN_REALM.equalsIgnoreCase(realm)) {
        throw new IllegalArgumentException("realm is not allowed");
      }
      this.keycloak = upstream(keycloakUri, "Keycloak");
      this.browserRealm =
          "qa".equals(environment) && "sumak-qa".equals(realm) ? "/realms/" + realm : null;
      this.tokenPath = "/realms/" + realm + "/protocol/openid-connect/token";
    }
  }

  /** Whether the request is the GraphQL operation, with or without a configured upstream. */
  public boolean isGraphql(ServerWebExchange exchange) {
    return isPost(exchange, GRAPHQL_PATH);
  }

  /** Whether the request is the token operation of the configured realm. */
  public boolean isToken(ServerWebExchange exchange) {
    return tokenPath != null && isPost(exchange, tokenPath);
  }

  public boolean qaBrowserEnabled() {
    return browserRealm != null;
  }

  public boolean isBrowserOidc(ServerWebExchange exchange) {
    if (!qaBrowserEnabled()) return false;
    var request = exchange.getRequest();
    String path = request.getURI().getRawPath();
    if (HttpMethod.POST.equals(request.getMethod())) {
      return path.equals(browserRealm + "/login-actions/authenticate")
          || path.equals(browserRealm + "/protocol/openid-connect/logout");
    }
    return HttpMethod.GET.equals(request.getMethod())
        && (path.equals(browserRealm + "/protocol/openid-connect/auth")
            || path.equals(browserRealm + "/protocol/openid-connect/logout")
            || (request.getURI().getRawQuery() == null
                && path.length() < 512
                && LOGIN_ASSET.matcher(path).matches()));
  }

  URI bffAdmin() {
    return bffAdmin;
  }

  URI keycloak() {
    return keycloak;
  }

  private static boolean isPost(ServerWebExchange exchange, String path) {
    var request = exchange.getRequest();
    return HttpMethod.POST.equals(request.getMethod())
        && path.equals(request.getURI().getRawPath())
        && request.getURI().getRawQuery() == null;
  }

  private static URI upstream(String value, String name) {
    URI uri = URI.create(value);
    boolean web = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
    boolean originOnly =
        uri.getHost() != null
            && uri.getRawUserInfo() == null
            && uri.getRawQuery() == null
            && uri.getRawFragment() == null
            && (uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()));
    if (!web || !originOnly) {
      throw new IllegalArgumentException(name + " URI must be http(s)://host[:port]");
    }
    return uri;
  }
}
