package ec.gob.sumak.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StaffSubjectProofTest {
  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

  @Test
  void acceptsTheOwnedColumnLengths() {
    var proof = new StaffSubjectProof("r".repeat(255), "p".repeat(160), "m".repeat(32), NOW);

    assertThat(proof.staffDirectoryRef()).hasSize(255);
    assertThat(proof.proofRef()).hasSize(160);
    assertThat(proof.method()).hasSize(32);
  }

  @Test
  void rejectsBlankOrOverlongReferences() {
    for (String blank : new String[] {"", "  "}) {
      assertRejected(blank, "p", "m");
      assertRejected("r", blank, "m");
      assertRejected("r", "p", blank);
    }
    assertRejected("r".repeat(256), "p", "m");
    assertRejected("r", "p".repeat(161), "m");
    assertRejected("r", "p", "m".repeat(33));
  }

  @Test
  void rejectsNulls() {
    assertThatNullPointerException().isThrownBy(() -> new StaffSubjectProof(null, "p", "m", NOW));
    assertThatNullPointerException().isThrownBy(() -> new StaffSubjectProof("r", null, "m", NOW));
    assertThatNullPointerException().isThrownBy(() -> new StaffSubjectProof("r", "p", null, NOW));
    assertThatNullPointerException().isThrownBy(() -> new StaffSubjectProof("r", "p", "m", null));
  }

  @Test
  void linkedAccountRejectsCitizenAndRevokedInitialAssignments() {
    var identity = new OidcIdentity("https://issuer.example", "synthetic-staff");

    assertThatThrownBy(
            () ->
                IdentityAccount.linkInstitutional(
                    UUID.randomUUID(), identity, assignment(InstitutionalRole.CITIZEN, null)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("CITIZEN");
    assertThatThrownBy(
            () ->
                IdentityAccount.linkInstitutional(
                    UUID.randomUUID(),
                    identity,
                    assignment(InstitutionalRole.SUPER_ADMINISTRATOR, NOW)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("revoked");
  }

  private static void assertRejected(String ref, String proofRef, String method) {
    assertThatThrownBy(() -> new StaffSubjectProof(ref, proofRef, method, NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static RoleAssignment assignment(InstitutionalRole role, Instant revokedAt) {
    return new RoleAssignment(
        UUID.randomUUID(), role, "GLOBAL", "GLOBAL", NOW, null, revokedAt, "synthetic-granter");
  }
}
