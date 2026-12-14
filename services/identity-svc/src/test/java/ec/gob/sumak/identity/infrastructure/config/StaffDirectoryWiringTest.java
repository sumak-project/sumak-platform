package ec.gob.sumak.identity.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.identity.infrastructure.directory.ApprovedGroupRoles;
import ec.gob.sumak.identity.infrastructure.directory.LdapDirectorySettings;
import ec.gob.sumak.identity.infrastructure.directory.LdapStaffDirectory;
import ec.gob.sumak.identity.infrastructure.directory.UnavailableStaffDirectory;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** The staff directory is the LDAP one only when LDAP settings exist; otherwise it fails closed. */
class StaffDirectoryWiringTest {
  private final IdentityWiringConfiguration wiring = new IdentityWiringConfiguration();

  @Test
  void withoutLdapSettingsTheDirectoryFailsClosed() {
    assertThat(
            wiring.staffDirectory(
                provider(LdapDirectorySettings.class),
                provider(ApprovedGroupRoles.class),
                Clock.systemUTC()))
        .isInstanceOf(UnavailableStaffDirectory.class);
  }

  @Test
  void withLdapSettingsTheLdapDirectoryIsUsed() {
    var directory =
        wiring.staffDirectory(
            provider(LdapDirectorySettings.class, settings()),
            provider(ApprovedGroupRoles.class, new ApprovedGroupRoles(Map.of())),
            Clock.systemUTC());

    assertThat(directory).isInstanceOf(LdapStaffDirectory.class);
  }

  private static LdapDirectorySettings settings() {
    // Synthetic values; creating the directory opens no connection.
    return new LdapDirectorySettings(
        URI.create("ldaps://directory.sumak.test"),
        false,
        "cn=reader",
        "synthetic",
        "ou=people",
        "ou=groups",
        "entryUUID",
        "employeeType",
        "disabled",
        Duration.ofSeconds(1));
  }

  private static <T> ObjectProvider<T> provider(Class<T> type) {
    return new StaticListableBeanFactory().getBeanProvider(type);
  }

  private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
    return new StaticListableBeanFactory(Map.of("bean", bean)).getBeanProvider(type);
  }
}
