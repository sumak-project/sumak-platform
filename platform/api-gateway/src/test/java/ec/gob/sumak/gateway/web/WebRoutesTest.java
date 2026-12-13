package ec.gob.sumak.gateway.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import ec.gob.sumak.gateway.support.RawHttp;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The admin web over real HTTP, from a synthetic web root. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WebRoutesTest {
  private static final Path BASE = createWebRoot();

  @LocalServerPort int port;

  @DynamicPropertySource
  static void environment(DynamicPropertyRegistry registry) {
    registry.add("GATEWAY_WEB_ROOT", () -> BASE.resolve("web").toString());
    registry.add("GATEWAY_KEYCLOAK_URI", () -> "http://127.0.0.1:1");
    registry.add("GATEWAY_KEYCLOAK_REALM", () -> "sumak-test");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/index.html"})
  void servesThePageWithItsSecurityHeaders(String target) {
    String response = send("GET", target);

    assertThat(RawHttp.status(response)).isEqualTo(200);
    assertThat(response)
        .containsIgnoringCase("Content-Type: text/html")
        .containsIgnoringCase("Content-Security-Policy: default-src 'self'")
        .containsIgnoringCase("X-Content-Type-Options: nosniff")
        .endsWith("<title>synthetic</title>");
  }

  @Test
  void servesAnAssetAndTheRuntimeRealm() {
    assertThat(send("GET", "/assets/app-1a.js"))
        .containsIgnoringCase("javascript")
        .endsWith("export {};");
    assertThat(send("GET", "/app-config.json")).endsWith("{\"realm\":\"sumak-test\"}");
    assertThat(RawHttp.status(send("HEAD", "/"))).isEqualTo(200);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"/?code=synthetic&state=synthetic", "/?state=s&session_state=ss&iss=i&code=c"})
  void servesIndexForOidcCallbackParameters(String target) {
    var assets = new WebAssets(BASE.resolve("web").toString(), "sumak-qa", true);
    var exchange =
        MockServerWebExchange.from(
            MockServerHttpRequest.method(HttpMethod.GET, URI.create(target)));

    assertThat(assets.matches(exchange)).isTrue();
    assertThat(assets.file("/")).contains(BASE.resolve("web/index.html"));
  }

  @Test
  void servesLogoOnlyForQaAndAcceptsOnlyExactValidGetCallbacks() throws IOException {
    Path logo = BASE.resolve("web/brand/logo_SUMAK.jpeg");
    Files.createDirectories(logo.getParent());
    Files.writeString(logo, "synthetic-logo");
    var assets = new WebAssets(BASE.resolve("web").toString(), "sumak-qa", true);

    assertThat(assets.file("/brand/logo_SUMAK.jpeg")).contains(logo);
    assertThat(assets.matches(exchange("GET", "/?state=s&code=c"))).isTrue();
    assertThat(assets.matches(exchange("GET", "/?state=s&error=access_denied"))).isTrue();
    assertThat(assets.matches(exchange("GET", "/?state=s&code=c&code=d"))).isFalse();
    assertThat(assets.matches(exchange("GET", "/?state=%20&code=c"))).isFalse();
    assertThat(assets.matches(exchange("GET", "/?state=s&code=c&extra=x"))).isFalse();
    assertThat(assets.matches(exchange("HEAD", "/?state=s&code=c"))).isFalse();
    assertThat(
            new WebAssets(BASE.resolve("web").toString(), "sumak-test")
                .file("/brand/logo_SUMAK.jpeg"))
        .isEmpty();
    assertThat(
            new WebAssets(BASE.resolve("web").toString(), "sumak-test")
                .matches(exchange("GET", "/?state=s&code=c")))
        .isFalse();
  }

  private static MockServerWebExchange exchange(String method, String target) {
    return MockServerWebExchange.from(
        MockServerHttpRequest.method(HttpMethod.valueOf(method), URI.create(target)));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/assets",
        "/assets/",
        "/assets/missing.js",
        "/assets/nested/file.js",
        "/assets/link.js",
        "/assets/../index.html",
        "/assets/%2e%2e/index.html",
        "/assets/..%2f..%2fsecret.txt",
        "/secret.txt",
        "/index.html/",
        "/index.html?a=b",
        "/?code=synthetic",
        "/?state=synthetic",
        "/?code=synthetic&unexpected=value",
        "/?error=login_failed&state=synthetic",
        "/?a=b",
        "//",
        "/login",
        "/app-config.json/"
      })
  void deniesEveryOtherPath(String target) {
    String response = send("GET", target);

    assertThat(RawHttp.status(response)).isIn(400, 401, 403, 404);
    assertThat(response).doesNotContain("synthetic");
  }

  @ParameterizedTest
  @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE"})
  void deniesEveryOtherMethod(String method) {
    assertThat(RawHttp.status(send(method, "/"))).isIn(400, 401, 403, 404, 405);
  }

  @Test
  void publishesFirebaseAndItsServiceWorkerOnlyWhenFullyConfigured() throws IOException {
    Path worker = BASE.resolve("web/firebase-messaging-sw.js");
    Files.writeString(worker, "// synthetic");
    var firebase = new LinkedHashMap<String, String>();
    WebAssets.FIREBASE_KEYS.forEach(key -> firebase.put(key, "synthetic-" + key));
    String root = BASE.resolve("web").toString();

    var assets = new WebAssets(root, "sumak-qa", true, firebase);
    assertThat(assets.config())
        .containsEntry("firebase", firebase)
        .containsEntry("qaBrowser", true);
    assertThat(assets.matches(exchange("GET", "/firebase-messaging-sw.js"))).isTrue();

    var disabled = new WebAssets(root, "sumak-qa", true);
    assertThat(disabled.config()).doesNotContainKey("firebase");
    assertThat(disabled.matches(exchange("GET", "/firebase-messaging-sw.js"))).isFalse();

    firebase.remove("vapidKey");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new WebAssets(root, "sumak-qa", true, firebase));
  }

  @Test
  void servesNothingWithoutARootAndRejectsAnUnusableOne() {
    assertThat(new WebAssets("", "").file("/")).isEmpty();
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new WebAssets(BASE.toString(), "sumak-test"));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new WebAssets(BASE.resolve("web").toString(), ""));
  }

  private String send(String method, String target) {
    return RawHttp.send(port, method, target, "", "");
  }

  private static Path createWebRoot() {
    try {
      Path base = Files.createTempDirectory("gateway-web");
      Path web = base.resolve("web");
      Files.createDirectories(web.resolve("assets/nested"));
      Files.writeString(web.resolve("index.html"), "<title>synthetic</title>");
      Files.writeString(web.resolve("assets/app-1a.js"), "export {};");
      Files.writeString(web.resolve("assets/nested/file.js"), "synthetic");
      Path secret = Files.writeString(base.resolve("secret.txt"), "synthetic");
      Files.createSymbolicLink(web.resolve("assets/link.js"), secret);
      return base;
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }
}
