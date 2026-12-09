package ec.gob.sumak.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** SCRUM-74 / RF-AUTH-14: effect of suspension and reactivation on roles. Synthetic data only. */
class IdentityAccountReactivationTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final InstitutionalRole ROLE = InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;

  @Test
  void linkedInitialRoleIsRecordedButGrantsNothingUntilActivation() {
    var initial = assignment("w-1", null, null);

    var account = IdentityAccount.linkInstitutional(UUID.randomUUID(), identity(), initial);

    assertThat(account.channel()).isEqualTo(IdentityChannel.STAFF);
    assertThat(account.status()).isEqualTo(AccountStatus.PENDING);
    assertThat(account.version()).isEqualTo(IdentityAccount.INITIAL_VERSION);
    assertThat(account.assignments()).containsExactly(initial);
    assertThat(account.isAuthorized(ROLE, "WORKS", "w-1", NOW)).isFalse();

    account.activate();

    assertThat(account.isAuthorized(ROLE, "WORKS", "w-1", NOW)).isTrue();
  }

  @Test
  void suspensionWithholdsRolesWithoutRevokingThemAndReactivationRestoresThem() {
    var granted = assignment("w-1", null, null);
    var account = active(granted);

    account.suspend();

    assertThat(account.assignments()).containsExactly(granted);
    assertThat(account.activeAssignments(NOW)).isEmpty();
    assertThat(account.isAuthorized(ROLE, "WORKS", "w-1", NOW)).isFalse();

    account.reactivate();

    assertThat(account.assignments()).containsExactly(granted);
    assertThat(account.activeAssignments(NOW)).containsExactly(granted);
    assertThat(account.isAuthorized(ROLE, "WORKS", "w-1", NOW)).isTrue();
  }

  @Test
  void reactivationDoesNotReviveExpiredOrRevokedRoles() {
    var expiresWhileSuspended = assignment("expiring", NOW.plusSeconds(10), null);
    var revoked = assignment("revoked", null, NOW.minusSeconds(1));
    var account = active(expiresWhileSuspended, revoked);

    account.suspend();
    account.reactivate();

    assertThat(account.activeAssignments(NOW.plusSeconds(10))).isEmpty();
    assertThat(account.isAuthorized(ROLE, "WORKS", "revoked", NOW)).isFalse();
  }

  private static IdentityAccount active(RoleAssignment... assignments) {
    return IdentityAccount.restore(
        UUID.randomUUID(),
        identity(),
        IdentityChannel.STAFF,
        AccountStatus.ACTIVE,
        3,
        List.of(assignments));
  }

  private static OidcIdentity identity() {
    return new OidcIdentity("https://issuer.example/oidc", "synthetic-staff");
  }

  private static RoleAssignment assignment(String ref, Instant validUntil, Instant revokedAt) {
    return new RoleAssignment(
        UUID.randomUUID(),
        ROLE,
        "WORKS",
        ref,
        NOW.minusSeconds(3600),
        validUntil,
        revokedAt,
        "synthetic-granter");
  }
}
