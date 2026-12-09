package ec.gob.sumak.identity.infrastructure.directory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class LdapDirectorySettingsTest {
  private static final URI LDAPS = URI.create("ldaps://directory.example:636");
  private static final URI LDAP = URI.create("ldap://directory.example:389");
  private static final String PASSWORD = "synthetic-bind-secret";

  private static LdapDirectorySettings settings(
      URI url, boolean plain, String text, Duration timeout) {
    return new LdapDirectorySettings(
        url,
        plain,
        text == null ? "cn=reader" : text,
        PASSWORD,
        "ou=staff",
        "ou=groups",
        "entryUUID",
        "employeeType",
        "disabled",
        timeout);
  }

  @Test
  void acceptsLdaps() {
    assertThat(settings(LDAPS, false, null, Duration.ofSeconds(3)).url()).isEqualTo(LDAPS);
  }

  @Test
  void rejectsPlainLdapUnlessAllowed() {
    assertThatThrownBy(() -> settings(LDAP, false, null, Duration.ofSeconds(3)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(settings(LDAP, true, null, Duration.ofSeconds(3)).allowPlain()).isTrue();
  }

  @Test
  void rejectsOtherSchemesAndRelativeUrls() {
    assertThatThrownBy(
            () -> settings(URI.create("http://x.example"), true, null, Duration.ofSeconds(3)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> settings(URI.create("ldaps:///"), false, null, Duration.ofSeconds(3)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> settings(URI.create("directory"), false, null, Duration.ofSeconds(3)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"  "})
  void rejectsBlankFields(String blank) {
    Duration t = Duration.ofSeconds(3);
    assertThatThrownBy(
            () -> new LdapDirectorySettings(LDAPS, false, blank, "p", "u", "g", "a", "d", "v", t))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("bindDn");
    assertThatThrownBy(
            () -> new LdapDirectorySettings(LDAPS, false, "b", blank, "u", "g", "a", "d", "v", t))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("bindPassword");
    assertThatThrownBy(
            () -> new LdapDirectorySettings(LDAPS, false, "b", "p", blank, "g", "a", "d", "v", t))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("userBaseDn");
    assertThatThrownBy(
            () -> new LdapDirectorySettings(LDAPS, false, "b", "p", "u", blank, "a", "d", "v", t))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("groupBaseDn");
    assertThatThrownBy(
            () -> new LdapDirectorySettings(LDAPS, false, "b", "p", "u", "g", blank, "d", "v", t))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("uuidAttribute");
    assertThatThrownBy(
            () -> new LdapDirectorySettings(LDAPS, false, "b", "p", "u", "g", "a", blank, "v", t))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("disabledAttribute");
    assertThatThrownBy(
            () -> new LdapDirectorySettings(LDAPS, false, "b", "p", "u", "g", "a", "d", blank, t))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("disabledValue");
  }

  @Test
  void timeoutMustBeBetweenOneMsAndThirtySeconds() {
    assertThatThrownBy(() -> settings(LDAPS, false, null, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> settings(LDAPS, false, null, Duration.ofMillis(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> settings(LDAPS, false, null, Duration.ofSeconds(31)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(settings(LDAPS, false, null, Duration.ofMillis(1)).timeout())
        .isEqualTo(Duration.ofMillis(1));
    assertThat(settings(LDAPS, false, null, Duration.ofSeconds(30)).timeout())
        .isEqualTo(Duration.ofSeconds(30));
  }

  @Test
  void toStringHidesThePassword() {
    String text = settings(LDAPS, false, null, Duration.ofSeconds(3)).toString();

    assertThat(text).doesNotContain(PASSWORD).doesNotContain("cn=reader");
  }
}
