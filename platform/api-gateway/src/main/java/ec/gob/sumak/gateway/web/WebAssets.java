package ec.gob.sumak.gateway.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.web.server.ServerWebExchange;

/**
 * The static files of the admin web, listed once at startup. Only {@code GET} or {@code HEAD} of an
 * exact raw path matches. Only the QA root callback accepts a query.
 */
public final class WebAssets {
  static final String CONFIG_PATH = "/app-config.json";

  /** Served only where push is configured. */
  static final String SERVICE_WORKER_PATH = "/firebase-messaging-sw.js";

  /** Fields of the public Firebase web configuration the page expects. */
  static final List<String> FIREBASE_KEYS =
      List.of("apiKey", "authDomain", "projectId", "messagingSenderId", "appId", "vapidKey");

  private final Map<String, Path> files;
  private final String realm;
  private final boolean qaBrowser;
  private final Map<String, String> firebase;
  private static final Set<String> CALLBACK_KEYS =
      Set.of("state", "code", "session_state", "iss", "error", "error_description");

  /**
   * A blank root serves nothing.
   *
   * @throws IllegalArgumentException if the root has no {@code index.html} or the realm is missing
   */
  public WebAssets(String root, String realm) {
    this(root, realm, false);
  }

  WebAssets(String root, String realm, boolean qaBrowser) {
    this(root, realm, qaBrowser, Map.of());
  }

  /**
   * @param firebase public web identifiers and VAPID public key; empty or blank values disable push
   * @throws IllegalArgumentException if only some Firebase values are set
   */
  WebAssets(String root, String realm, boolean qaBrowser, Map<String, String> firebase) {
    this.realm = realm;
    this.qaBrowser = qaBrowser;
    this.firebase = completeFirebase(firebase);
    if (root.isBlank()) {
      this.files = Map.of();
      return;
    }
    Path directory = Path.of(root);
    Path index = directory.resolve("index.html");
    if (!isFile(index)) {
      throw new IllegalArgumentException("web root has no index.html");
    }
    // PublicRoutes validates the realm; here it only has to exist.
    if (realm.isBlank()) {
      throw new IllegalArgumentException("web root requires the Keycloak realm");
    }
    var found = new HashMap<String, Path>();
    found.put("/", index);
    found.put("/index.html", index);
    Path logo = directory.resolve("brand/logo_SUMAK.jpeg");
    if (qaBrowser
        && Files.isDirectory(logo.getParent(), LinkOption.NOFOLLOW_LINKS)
        && isFile(logo)) {
      found.put("/brand/logo_SUMAK.jpeg", logo);
    }
    Path worker = directory.resolve("firebase-messaging-sw.js");
    if (!this.firebase.isEmpty() && isFile(worker)) {
      found.put(SERVICE_WORKER_PATH, worker);
    }
    Path assets = directory.resolve("assets");
    if (Files.isDirectory(assets, LinkOption.NOFOLLOW_LINKS)) {
      try (var entries = Files.list(assets)) {
        entries
            .filter(WebAssets::isFile)
            .forEach(file -> found.put("/assets/" + file.getFileName(), file));
      } catch (IOException failure) {
        throw new UncheckedIOException(failure);
      }
    }
    this.files = Map.copyOf(found);
  }

  /** Whether the request reads one of the web files or the web configuration. */
  public boolean matches(ServerWebExchange exchange) {
    var request = exchange.getRequest();
    var method = request.getMethod();
    String path = request.getURI().getRawPath();
    return (HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method))
        && (request.getURI().getRawQuery() == null
            || (qaBrowser
                && "/".equals(path)
                && HttpMethod.GET.equals(method)
                && isCallback(exchange)))
        && (files.containsKey(path) || (!files.isEmpty() && CONFIG_PATH.equals(path)));
  }

  private static boolean isCallback(ServerWebExchange exchange) {
    var params = exchange.getRequest().getQueryParams();
    if (!params.containsKey("state")
        || !CALLBACK_KEYS.containsAll(params.keySet())
        || !params.values().stream()
            .allMatch(v -> v.size() == 1 && v.get(0) != null && !v.get(0).isBlank())) {
      return false;
    }
    return params.containsKey("code")
        ? !params.containsKey("error") && !params.containsKey("error_description")
        : "access_denied".equals(params.getFirst("error"));
  }

  Map<String, Object> config() {
    var config = new HashMap<String, Object>();
    config.put("realm", realm);
    if (qaBrowser) {
      config.put("qaBrowser", true);
    }
    if (!firebase.isEmpty()) {
      config.put("firebase", firebase);
    }
    return Map.copyOf(config);
  }

  boolean pushEnabled() {
    return !firebase.isEmpty();
  }

  private static Map<String, String> completeFirebase(Map<String, String> values) {
    var present = new LinkedHashMap<String, String>();
    for (String key : FIREBASE_KEYS) {
      String value = values.getOrDefault(key, "").strip();
      if (!value.isEmpty()) {
        present.put(key, value);
      }
    }
    if (!present.isEmpty() && present.size() != FIREBASE_KEYS.size()) {
      throw new IllegalArgumentException("the Firebase web configuration is incomplete");
    }
    return Collections.unmodifiableMap(present);
  }

  Optional<Path> file(String path) {
    return Optional.ofNullable(files.get(path));
  }

  private static boolean isFile(Path path) {
    return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
  }
}
