package ec.gob.sumak.gateway.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpMethod;
import org.springframework.web.server.ServerWebExchange;

/**
 * The static files of the admin web, listed once at startup. Only {@code GET} or {@code HEAD} of an
 * exact raw path without query matches, so a request never becomes a file system path.
 */
public final class WebAssets {
  static final String CONFIG_PATH = "/app-config.json";

  private final Map<String, Path> files;
  private final String realm;

  /**
   * A blank root serves nothing.
   *
   * @throws IllegalArgumentException if the root has no {@code index.html} or the realm is missing
   */
  public WebAssets(String root, String realm) {
    this.realm = realm;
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
        && request.getURI().getRawQuery() == null
        && (files.containsKey(path) || (!files.isEmpty() && CONFIG_PATH.equals(path)));
  }

  Optional<Path> file(String path) {
    return Optional.ofNullable(files.get(path));
  }

  String realm() {
    return realm;
  }

  private static boolean isFile(Path path) {
    return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
  }
}
