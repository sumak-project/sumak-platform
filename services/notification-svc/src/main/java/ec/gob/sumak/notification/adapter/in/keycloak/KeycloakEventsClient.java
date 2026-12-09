package ec.gob.sumak.notification.adapter.in.keycloak;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads LOGIN and LOGOUT events from the Keycloak admin REST API with a client-credentials service
 * account. Tokens, secrets, IP addresses and response bodies are never logged. HTTP (no TLS) is
 * accepted only when explicitly allowed, for the local stack.
 */
final class KeycloakEventsClient implements KeycloakEventSource {
  private static final Logger LOG = LoggerFactory.getLogger(KeycloakEventsClient.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final int MAX_EVENTS = 200;

  private final URI base;
  private final String realm;
  private final String clientId;
  private final String clientSecret;
  private final Clock clock;
  private final HttpClient http;
  // Optional user login (password grant, public client) for the master realm; see passwordGrant().
  private String tokenRealm;
  private String username;
  private String password;
  private String token;
  private Instant tokenExpiry = Instant.EPOCH;

  KeycloakEventsClient(
      String baseUrl,
      String realm,
      String clientId,
      String clientSecret,
      boolean allowHttp,
      Clock clock) {
    if (isBlank(baseUrl) || isBlank(realm) || isBlank(clientId) || isBlank(clientSecret)) {
      throw new IllegalArgumentException(
          "the Keycloak poller requires a base URL, realm, client id and client secret");
    }
    URI uri;
    try {
      uri =
          URI.create(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl);
    } catch (IllegalArgumentException invalid) {
      throw new IllegalArgumentException("the Keycloak base URL is invalid");
    }
    boolean https = "https".equalsIgnoreCase(uri.getScheme());
    if (uri.getHost() == null
        || (!https && !(allowHttp && "http".equalsIgnoreCase(uri.getScheme())))) {
      throw new IllegalArgumentException(
          "the Keycloak base URL must use HTTPS (HTTP only with NOTIFICATION_KEYCLOAK_ALLOW_HTTP)");
    }
    this.base = uri;
    this.realm = URLEncoder.encode(realm, StandardCharsets.UTF_8);
    this.clientId = clientId;
    this.clientSecret = clientSecret;
    this.clock = Objects.requireNonNull(clock, "clock");
    this.http =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
  }

  /**
   * Uses a dedicated admin user (password grant, client {@code admin-cli}) of {@code tokenRealm}
   * instead of the service account. Keycloak 26 answers 401 to service-account tokens on the admin
   * events API in the local stack, while a user token with {@code view-events} works. Local use
   * only; QA/PROD keep the service account.
   */
  KeycloakEventsClient passwordGrant(String tokenRealm, String username, String password) {
    if (isBlank(tokenRealm) || isBlank(username) || isBlank(password)) {
      throw new IllegalArgumentException(
          "the Keycloak user login requires a realm, user and password");
    }
    this.tokenRealm = URLEncoder.encode(tokenRealm, StandardCharsets.UTF_8);
    this.username = username;
    this.password = password;
    return this;
  }

  @Override
  public List<KeycloakEvent> fetch(Instant since) throws IOException, InterruptedException {
    var date = LocalDate.ofInstant(since, ZoneOffset.UTC);
    var uri =
        URI.create(
            base
                + "/admin/realms/"
                + realm
                + "/events?type=LOGIN&type=LOGOUT&max="
                + MAX_EVENTS
                + "&dateFrom="
                + date);
    var response = send(authorized(uri).GET().build());
    if (response.statusCode() == 401) {
      token = null;
      tokenExpiry = Instant.EPOCH;
    }
    if (response.statusCode() != 200) {
      throw new IOException("events request answered HTTP " + response.statusCode());
    }
    try {
      var events = new ArrayList<KeycloakEvent>();
      for (JsonNode node : JSON.readTree(response.body())) {
        String type = node.path("type").asString("");
        String userId = node.path("userId").asString("");
        long time = node.path("time").asLong(0);
        if (!userId.isEmpty() && time > 0 && ("LOGIN".equals(type) || "LOGOUT".equals(type))) {
          boolean replaced =
              "LOGOUT".equals(type)
                  && "session_replaced".equals(node.path("details").path("reason").asString(""));
          events.add(new KeycloakEvent(type, time, userId, replaced));
        }
      }
      return events;
    } catch (JacksonException unreadable) {
      throw new IOException("events response is not JSON");
    }
  }

  private HttpRequest.Builder authorized(URI uri) throws IOException, InterruptedException {
    return HttpRequest.newBuilder(uri)
        .timeout(TIMEOUT)
        .header("Authorization", "Bearer " + accessToken())
        .header("Accept", "application/json");
  }

  private String accessToken() throws IOException, InterruptedException {
    if (token != null && clock.instant().isBefore(tokenExpiry)) {
      return token;
    }
    String form =
        username == null
            ? "grant_type=client_credentials&client_id="
                + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&client_secret="
                + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8)
            : "grant_type=password&client_id=admin-cli&username="
                + URLEncoder.encode(username, StandardCharsets.UTF_8)
                + "&password="
                + URLEncoder.encode(password, StandardCharsets.UTF_8);
    String tokenPath = username == null ? realm : tokenRealm;
    var request =
        HttpRequest.newBuilder(
                URI.create(base + "/realms/" + tokenPath + "/protocol/openid-connect/token"))
            .timeout(TIMEOUT)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build();
    var response = send(request);
    if (response.statusCode() != 200) {
      throw new IOException("token request answered HTTP " + response.statusCode());
    }
    try {
      var body = JSON.readTree(response.body());
      String value = body.path("access_token").asString("");
      if (value.isEmpty()) {
        throw new IOException("token response has no access token");
      }
      long seconds = Math.max(body.path("expires_in").asLong(60), 20);
      token = value;
      tokenExpiry = clock.instant().plusSeconds(seconds - 10);
      LOG.atDebug().addKeyValue("operation", "keycloak_token").log("Service token refreshed");
      return value;
    } catch (JacksonException unreadable) {
      throw new IOException("token response is not JSON");
    }
  }

  private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
