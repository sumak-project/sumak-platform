package ec.gob.sumak.identity.infrastructure.oidc;

import com.nimbusds.jose.util.JSONObjectUtils;
import ec.gob.sumak.identity.application.CitizenRegistration;
import ec.gob.sumak.identity.application.port.CitizenProvider;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ends the sessions of a user through the Keycloak administration API, authenticating with the
 * client credentials grant. The subject is the Keycloak user id. Only a {@code 204} confirms the
 * termination; every other outcome, including an unknown user, fails.
 */
public final class KeycloakProviderSessions implements IdentityProviderSessions, CitizenProvider {
  private static final Duration TIMEOUT = Duration.ofSeconds(2);

  private static final Logger LOG = LoggerFactory.getLogger(KeycloakProviderSessions.class);

  private final KeycloakAdminSettings settings;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

  public KeycloakProviderSessions(KeycloakAdminSettings settings) {
    this.settings = Objects.requireNonNull(settings, "settings");
  }

  @Override
  public void terminateSessions(OidcIdentity identity) {
    Objects.requireNonNull(identity, "identity");
    try {
      terminate(identity);
      LOG.atDebug()
          .addKeyValue("operation", "identity.oidc.terminate_sessions")
          .log("provider sessions terminated");
    } catch (ProviderSessionTerminationException failure) {
      // The exception carries no detail; the subject is never logged.
      LOG.atWarn()
          .addKeyValue("operation", "identity.oidc.terminate_sessions")
          .addKeyValue("error_code", "SESSION_TERMINATION_FAILED")
          .log("provider session termination failed");
      throw failure;
    }
  }

  /** Never expose usable credentials until the fixed role mapping has succeeded. */
  @Override
  public boolean create(CitizenRegistration input) {
    String token = administrationToken();
    var role = admin(token, "GET", "/roles/CITIZEN", null);
    if (role.statusCode() != 200) return false;
    try {
      var citizen = JSONObjectUtils.parse(role.body());
      if (!"CITIZEN".equals(citizen.get("name"))
          || !Boolean.FALSE.equals(citizen.get("composite"))) {
        return false;
      }
      var user =
          Map.<String, Object>of(
              "username",
              input.cedula(),
              "firstName",
              input.firstNames(),
              "lastName",
              input.lastNames(),
              "email",
              input.email(),
              "enabled",
              false,
              "credentials",
              List.of(Map.of("type", "password", "temporary", false, "value", input.password())));
      var created = admin(token, "POST", "/users", JSONObjectUtils.toJSONString(user));
      if (created.statusCode() != 201) return false;
      String location = created.headers().firstValue("Location").orElseThrow();
      String path = "/users/" + UUID.fromString(location.substring(location.lastIndexOf('/') + 1));
      String mapping = "[" + JSONObjectUtils.toJSONString(citizen) + "]";
      if (admin(token, "POST", path + "/role-mappings/realm", mapping).statusCode() != 204) {
        LOG.warn("Citizen mapping failed; account remains disabled");
        return false;
      }
      return admin(token, "PUT", path, "{\"enabled\":true}").statusCode() == 204;
    } catch (ParseException invalid) {
      return false;
    }
  }

  private HttpResponse<String> admin(String token, String method, String path, String body) {
    return send(
        HttpRequest.newBuilder(URI.create(realmBase() + path))
            .timeout(TIMEOUT)
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json")
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body))
            .build());
  }

  private void terminate(OidcIdentity identity) {
    String subject = identity.subject();
    // Dot segments would change the target path even when encoded by some servers.
    if (!settings.issuer().equals(identity.issuer()) || subject.matches("\\.{1,2}")) {
      throw new ProviderSessionTerminationException();
    }
    var logout =
        HttpRequest.newBuilder(
                URI.create(
                    realmBase() + "/users/" + encode(subject).replace("+", "%20") + "/logout"))
            .timeout(TIMEOUT)
            .header("Authorization", "Bearer " + administrationToken())
            .POST(HttpRequest.BodyPublishers.noBody())
            .build();
    if (send(logout).statusCode() != 204) {
      throw new ProviderSessionTerminationException();
    }
  }

  /** The realm URL without trailing slashes, trimmed in linear time. */
  private String realmBase() {
    String url = settings.realmUrl().toString();
    int end = url.length();
    while (end > 0 && url.charAt(end - 1) == '/') {
      end--;
    }
    return url.substring(0, end);
  }

  /** A token per termination: they are rare, so nothing is cached. */
  private String administrationToken() {
    String form =
        "grant_type=client_credentials&client_id="
            + encode(settings.clientId())
            + "&client_secret="
            + encode(settings.clientSecret());
    var response =
        send(
            HttpRequest.newBuilder(settings.tokenUri())
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build());
    if (response.statusCode() != 200) {
      throw new ProviderSessionTerminationException();
    }
    try {
      var body = JSONObjectUtils.parse(response.body());
      // The parser returns null for a literal "null" body.
      String token = body == null ? null : JSONObjectUtils.getString(body, "access_token");
      if (token == null || !token.matches("[A-Za-z0-9._~+/=-]+")) {
        throw new ProviderSessionTerminationException();
      }
      return token;
    } catch (ParseException invalid) {
      throw new ProviderSessionTerminationException();
    }
  }

  private HttpResponse<String> send(HttpRequest request) {
    try {
      return http.send(request, HttpResponse.BodyHandlers.ofString());
    } catch (IOException unreachable) {
      throw new ProviderSessionTerminationException();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new ProviderSessionTerminationException();
    }
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
