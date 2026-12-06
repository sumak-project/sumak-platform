package ec.gob.sumak.identity.infrastructure.directory;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/**
 * Read-only connection settings of the institutional LDAP directory.
 *
 * @param url {@code ldaps://} outside the local stack
 * @param allowPlain permits {@code ldap://}, only for the local stand-in
 * @param uuidAttribute immutable attribute whose value Keycloak embeds in a federated subject
 *     ({@code entryUUID} on OpenLDAP, {@code objectGUID} on AD)
 * @param disabledAttribute attribute that marks a disabled account when it equals {@code
 *     disabledValue}
 */
public record LdapDirectorySettings(
    URI url,
    boolean allowPlain,
    String bindDn,
    String bindPassword,
    String userBaseDn,
    String groupBaseDn,
    String uuidAttribute,
    String disabledAttribute,
    String disabledValue,
    Duration timeout) {

  public LdapDirectorySettings {
    Objects.requireNonNull(url, "url");
    String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase();
    if (!(scheme.equals("ldaps") || scheme.equals("ldap") && allowPlain) || url.getHost() == null) {
      throw new IllegalArgumentException("url must be an absolute ldaps:// URL");
    }
    requireText(bindDn, "bindDn");
    requireText(bindPassword, "bindPassword");
    requireText(userBaseDn, "userBaseDn");
    requireText(groupBaseDn, "groupBaseDn");
    requireText(uuidAttribute, "uuidAttribute");
    requireText(disabledAttribute, "disabledAttribute");
    requireText(disabledValue, "disabledValue");
    Objects.requireNonNull(timeout, "timeout");
    if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(30)) > 0) {
      throw new IllegalArgumentException("timeout must be between 1 ms and 30 s");
    }
  }

  private static void requireText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
  }

  @Override
  public String toString() {
    return "LdapDirectorySettings[url=" + url + "]";
  }
}
