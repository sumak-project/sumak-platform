package ec.gob.sumak.identity.infrastructure.oidc;

import java.net.URI;
import java.util.Objects;

/**
 * Confidential client allowed to end user sessions in one Keycloak realm.
 *
 * @param issuer issuer of the realm; subjects of other issuers are refused
 * @param realmUrl administration URL of the realm, {@code .../admin/realms/<realm>}
 * @param allowHttp permits plain HTTP, for a provider reachable only inside a cluster
 */
public record KeycloakAdminSettings(
    String issuer,
    URI realmUrl,
    URI tokenUri,
    String clientId,
    String clientSecret,
    boolean allowHttp) {

  public KeycloakAdminSettings {
    requireText(issuer, "issuer");
    requireText(clientId, "clientId");
    requireText(clientSecret, "clientSecret");
    requireUrl(realmUrl, "realmUrl", allowHttp);
    requireUrl(tokenUri, "tokenUri", allowHttp);
  }

  private static void requireText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
  }

  private static void requireUrl(URI url, String name, boolean allowHttp) {
    Objects.requireNonNull(url, name);
    boolean https = "https".equalsIgnoreCase(url.getScheme());
    boolean http = "http".equalsIgnoreCase(url.getScheme());
    if (!(https || http && allowHttp)
        || url.getHost() == null
        || url.getQuery() != null
        || url.getFragment() != null) {
      throw new IllegalArgumentException(name + " must be an absolute HTTPS URL");
    }
  }

  @Override
  public String toString() {
    return "KeycloakAdminSettings[realmUrl=" + realmUrl + "]";
  }
}
