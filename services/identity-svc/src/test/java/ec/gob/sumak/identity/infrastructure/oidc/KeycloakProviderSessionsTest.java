package ec.gob.sumak.identity.infrastructure.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SCRUM-62: Keycloak termination against a loopback server. Synthetic values only. */
class KeycloakProviderSessionsTest {
  private static final String ISSUER = "https://issuer.example/realms/synthetic";
  private static final String SECRET = "synthetic secret&=+%";
  private static final String SUBJECT = "synthetic subject/?#+%á";
  private static final String TOKEN = "synthetic.admin-token_1~+/=";

  private final List<Received> requests = new CopyOnWriteArrayList<>();
  private HttpServer server;
  private volatile int tokenStatus = 200;
  private volatile String tokenBody = "{\"access_token\":\"" + TOKEN + "\"}";
  private volatile int logoutStatus = 204;

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        exchange -> {
          var headers = exchange.getRequestHeaders();
          String path = exchange.getRequestURI().getRawPath();
          requests.add(
              new Received(
                  exchange.getRequestMethod(),
                  path,
                  headers.getFirst("Authorization"),
                  headers.getFirst("Content-Type"),
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
          boolean token = "/token".equals(path);
          byte[] body = (token ? tokenBody : "").getBytes(StandardCharsets.UTF_8);
          int status = token ? tokenStatus : logoutStatus;
          exchange.sendResponseHeaders(
              status, status == 204 || body.length == 0 ? -1 : body.length);
          if (status != 204 && body.length > 0) {
            exchange.getResponseBody().write(body);
          }
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/", "//"})
  void endsTheSessionsWithAClientCredentialsToken(String trailing) {
    sessions(trailing).terminateSessions(new OidcIdentity(ISSUER, SUBJECT));

    assertThat(requests)
        .containsExactly(
            new Received(
                "POST",
                "/token",
                null,
                "application/x-www-form-urlencoded",
                "grant_type=client_credentials&client_id=synthetic+client"
                    + "&client_secret=synthetic+secret%26%3D%2B%25"),
            new Received(
                "POST",
                "/admin/realms/synthetic/users/synthetic%20subject%2F%3F%23%2B%25%C3%A1/logout",
                "Bearer " + TOKEN,
                null,
                ""));
  }

  @ParameterizedTest
  @ValueSource(ints = {201, 302, 400, 401, 403, 500})
  void tokenStatusOtherThanOkFailsWithoutALogout(int status) {
    tokenStatus = status;

    assertFails(sessions(""));
    assertThat(requests).extracting(Received::path).containsExactly("/token");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "null",
        "{",
        "[]",
        "synthetic",
        "{}",
        "{\"access_token\":null}",
        "{\"access_token\":7}",
        "{\"access_token\":\"\"}",
        "{\"access_token\":\"two words\"}",
        "{\"access_token\":\"line\\r\\nbreak\"}"
      })
  void unusableTokenResponseFailsWithoutALogout(String body) {
    tokenBody = body;

    assertFails(sessions(""));
    assertThat(requests).extracting(Received::path).containsExactly("/token");
  }

  @ParameterizedTest
  @ValueSource(ints = {200, 302, 401, 404, 500})
  void onlyNoContentConfirmsTheTermination(int status) {
    logoutStatus = status;

    assertFails(sessions(""));
    assertThat(requests).hasSize(2);
  }

  @Test
  void unreachableProviderFails() {
    var sessions = sessions("");
    server.stop(0);

    assertFails(sessions);
  }

  @Test
  void foreignIssuerMakesNoRequest() {
    assertFails(sessions(""), new OidcIdentity("https://other.example/realms/synthetic", SUBJECT));
    assertThat(requests).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {".", ".."})
  void dotSegmentSubjectMakesNoRequest(String subject) {
    assertFails(sessions(""), new OidcIdentity(ISSUER, subject));
    assertThat(requests).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"realm", "token"})
  void plainHttpRequiresExplicitPermission(String which) {
    URI https = URI.create("https://issuer.example/endpoint");
    URI http = URI.create("http://keycloak.synthetic.svc/endpoint");
    URI realm = "realm".equals(which) ? http : https;
    URI token = "token".equals(which) ? http : https;

    assertThatThrownBy(() -> settings(realm, token, false))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(settings(realm, token, true).allowHttp()).isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "/relative",
        "ftp://issuer.example/x",
        "https:opaque",
        "https:///nohost",
        "https://issuer.example/x?q=1",
        "https://issuer.example/x#f"
      })
  void nonAbsoluteOrDecoratedUrlsAreRejected(String url) {
    URI valid = URI.create("https://issuer.example/endpoint");

    assertThatThrownBy(() -> settings(URI.create(url), valid, true))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> settings(valid, URI.create(url), true))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "  "})
  void blankTextSettingsAreRejected(String blank) {
    URI url = URI.create("https://issuer.example/endpoint");

    for (String[] text :
        new String[][] {{blank, "c", "s"}, {ISSUER, blank, "s"}, {ISSUER, "c", blank}}) {
      assertThatThrownBy(
              () -> new KeycloakAdminSettings(text[0], url, url, text[1], text[2], false))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void textualFormHidesTheClientAndItsSecret() {
    URI url = URI.create("https://issuer.example/endpoint");

    assertThat(settings(url, url, false).toString())
        .contains(url.toString())
        .doesNotContain(SECRET, "synthetic client");
  }

  private void assertFails(KeycloakProviderSessions sessions) {
    assertFails(sessions, new OidcIdentity(ISSUER, SUBJECT));
  }

  private void assertFails(KeycloakProviderSessions sessions, OidcIdentity identity) {
    assertThatThrownBy(() -> sessions.terminateSessions(identity))
        .isInstanceOf(ProviderSessionTerminationException.class)
        .hasMessage("identity provider did not confirm session termination")
        .hasNoCause()
        .satisfies(
            failure -> {
              var trace = new StringWriter();
              failure.printStackTrace(new PrintWriter(trace));
              assertThat(trace.toString()).doesNotContain(SECRET, SUBJECT, TOKEN);
              assertThat(failure.getSuppressed()).isEmpty();
            });
  }

  private KeycloakProviderSessions sessions(String trailing) {
    String host = server.getAddress().getAddress().getHostAddress();
    String base =
        "http://"
            + (host.contains(":") ? "[" + host + "]" : host)
            + ":"
            + server.getAddress().getPort();
    return new KeycloakProviderSessions(
        settings(
            URI.create(base + "/admin/realms/synthetic" + trailing),
            URI.create(base + "/token"),
            true));
  }

  private static KeycloakAdminSettings settings(URI realm, URI token, boolean allowHttp) {
    return new KeycloakAdminSettings(ISSUER, realm, token, "synthetic client", SECRET, allowHttp);
  }

  private record Received(
      String method, String path, String authorization, String contentType, String body) {}
}
