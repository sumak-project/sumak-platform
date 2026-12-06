package ec.gob.sumak.identity.infrastructure.directory;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LdapStaffDirectoryTest {
  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final String UUID = "11111111-aaaa-bbbb-cccc-222222222222";
  private static final String SUBJECT = "f:component-1:" + UUID;
  private static final ApprovedGroupRoles GROUPS =
      new ApprovedGroupRoles(Map.of("sumak-super-admins", InstitutionalRole.SUPER_ADMINISTRATOR));
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private static OidcIdentity identity(String subject) {
    return new OidcIdentity("https://issuer.example/realms/synthetic", subject);
  }

  private static LdapStaffDirectory directory(LdapLookup lookup) {
    return new LdapStaffDirectory(lookup, GROUPS, CLOCK);
  }

  private static LdapLookup returning(LdapLookup.Entry entry) {
    return uuid -> Optional.ofNullable(entry);
  }

  @Test
  void provesASubjectInAnApprovedGroup() {
    var directory =
        directory(returning(new LdapLookup.Entry(UUID, false, Set.of("Sumak-Super-Admins"))));

    Optional<StaffSubjectProof> proof = directory.verify(identity(SUBJECT));

    assertThat(proof).isPresent();
    assertThat(proof.get().staffDirectoryRef()).isEqualTo(UUID);
    assertThat(proof.get().proofRef()).isEqualTo("ldap:" + UUID);
    assertThat(proof.get().method()).isEqualTo("ldap");
  }

  @Test
  void proofNeverContainsTheSubject() {
    var directory =
        directory(returning(new LdapLookup.Entry(UUID, false, Set.of("sumak-super-admins"))));

    StaffSubjectProof proof = directory.verify(identity(SUBJECT)).orElseThrow();

    assertThat(proof.toString()).doesNotContain(SUBJECT).doesNotContain("component-1");
    assertThat(proof.proofRef()).doesNotContain(SUBJECT);
    assertThat(proof.staffDirectoryRef()).doesNotContain("f:");
  }

  @Test
  void disabledAccountIsNotProven() {
    var directory =
        directory(returning(new LdapLookup.Entry(UUID, true, Set.of("sumak-super-admins"))));

    assertThat(directory.verify(identity(SUBJECT))).isEmpty();
  }

  @Test
  void unknownSubjectIsNotProven() {
    assertThat(directory(returning(null)).verify(identity(SUBJECT))).isEmpty();
  }

  @Test
  void subjectWithoutAnApprovedGroupIsNotProven() {
    var directory = directory(returning(new LdapLookup.Entry(UUID, false, Set.of("other-group"))));
    var none = directory(returning(new LdapLookup.Entry(UUID, false, Set.of())));

    assertThat(directory.verify(identity(SUBJECT))).isEmpty();
    assertThat(none.verify(identity(SUBJECT))).isEmpty();
  }

  @Test
  void nonFederatedSubjectNeverReachesTheDirectory() {
    LdapLookup failing =
        uuid -> {
          throw new AssertionError("lookup must not be called");
        };

    assertThat(directory(failing).verify(identity("plain-subject-" + UUID))).isEmpty();
  }

  @Test
  void directoryFailureFailsClosed() {
    LdapLookup broken =
        uuid -> {
          throw new IllegalStateException("directory down");
        };

    assertThat(directory(broken).verify(identity(SUBJECT))).isEmpty();
  }

  @Test
  void lookupReceivesTheParsedDirectoryId() {
    String[] seen = new String[1];
    LdapLookup capture =
        uuid -> {
          seen[0] = uuid;
          return Optional.empty();
        };

    directory(capture).verify(identity(SUBJECT));

    assertThat(seen[0]).isEqualTo(UUID);
  }

  @Test
  void parsesDirectoryIds() {
    assertThat(LdapStaffDirectory.directoryId("f:comp:abc")).isEqualTo("abc");
    assertThat(LdapStaffDirectory.directoryId("f::abc")).isEqualTo("abc");
    assertThat(LdapStaffDirectory.directoryId("f:abc")).isNull();
    assertThat(LdapStaffDirectory.directoryId("f:comp:")).isNull();
    assertThat(LdapStaffDirectory.directoryId("f:comp: ")).isNull();
    assertThat(LdapStaffDirectory.directoryId("comp:abc")).isNull();
    assertThat(LdapStaffDirectory.directoryId("abc")).isNull();
  }
}
