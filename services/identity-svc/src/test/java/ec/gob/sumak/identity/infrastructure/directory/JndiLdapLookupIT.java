package ec.gob.sumak.identity.infrastructure.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** JNDI lookup against a throwaway OpenLDAP loaded with the synthetic local seed. */
@EnabledIf("dockerAvailable")
class JndiLdapLookupIT {
  private static final Path SEED = Path.of("src/test/resources/ldap/seed.ldif");
  private static final String ADMIN_PASSWORD = "synthetic-throwaway-admin";

  private static GenericContainer<?> ldap;
  private static JndiLdapLookup lookup;

  static boolean dockerAvailable() {
    try {
      return DockerClientFactory.instance().isDockerAvailable();
    } catch (RuntimeException e) {
      return false;
    }
  }

  @BeforeAll
  static void start() {
    ldap =
        new GenericContainer<>("osixia/openldap:1.5.0")
            .withEnv("LDAP_DOMAIN", "sumak.local")
            .withEnv("LDAP_ADMIN_PASSWORD", ADMIN_PASSWORD)
            .withCommand("--copy-service")
            .withCopyFileToContainer(
                MountableFile.forHostPath(SEED),
                "/container/service/slapd/assets/config/bootstrap/ldif/custom/seed.ldif")
            .withExposedPorts(389)
            .waitingFor(
                Wait.forLogMessage(".*slapd starting.*", 1)
                    .withStartupTimeout(Duration.ofSeconds(120)));
    ldap.start();
    var settings =
        new LdapDirectorySettings(
            URI.create("ldap://" + ldap.getHost() + ":" + ldap.getMappedPort(389)),
            true,
            "cn=admin,dc=sumak,dc=local",
            ADMIN_PASSWORD,
            "ou=staff,dc=sumak,dc=local",
            "ou=groups,dc=sumak,dc=local",
            "uid",
            "employeeType",
            "disabled",
            Duration.ofSeconds(10));
    lookup = new JndiLdapLookup(settings);
  }

  @AfterAll
  static void stop() {
    if (ldap != null) {
      ldap.stop();
    }
  }

  @Test
  void enabledUserInAnApprovedGroupIsFound() {
    var entry = lookup.findByUuid("synthetic.admin").orElseThrow();

    assertThat(entry.disabled()).isFalse();
    assertThat(entry.groups()).containsExactly("sumak-super-admins");
  }

  @Test
  void disabledUserIsFlagged() {
    var entry = lookup.findByUuid("synthetic.disabled").orElseThrow();

    assertThat(entry.disabled()).isTrue();
    assertThat(entry.groups()).contains("sumak-incidents-operators");
  }

  @Test
  void userWithoutGroupsHasNone() {
    var entry = lookup.findByUuid("synthetic.nogroup").orElseThrow();

    assertThat(entry.groups()).isEqualTo(Set.of());
  }

  @Test
  void unknownUserIsEmptyAndInjectionIsEscaped() {
    assertThat(lookup.findByUuid("nobody")).isEmpty();
    assertThat(lookup.findByUuid("*")).isEmpty();
  }
}
