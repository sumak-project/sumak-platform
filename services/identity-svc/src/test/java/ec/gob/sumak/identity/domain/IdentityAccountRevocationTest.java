package ec.gob.sumak.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * SCRUM-74 / RF-AUTH-14 and the {@code role_assignment} data model: revocation guards and re-grant.
 * Synthetic data only.
 */
class IdentityAccountRevocationTest {

  private static final Instant FROM = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant LATER = FROM.plusSeconds(60);

  @Test
  void revocationIsAcceptedFromTheStartInstantAndKeepsTheFirstTimestamp() {
    var assignment = assignment("w-1", null);

    var revoked = assignment.revoke(FROM);

    assertThat(revoked.revokedAt()).isEqualTo(FROM);
    assertThat(revoked.id()).isEqualTo(assignment.id());
    assertThat(revoked.revoke(LATER)).isSameAs(revoked);
    assertThat(assignment.revokedAt()).isNull();
  }

  @Test
  void revocationBeforeTheStartOrWithoutAnInstantIsRejected() {
    var assignment = assignment("w-1", null);

    for (var candidate : List.of(assignment, assignment.revoke(LATER))) {
      assertThatIllegalArgumentException().isThrownBy(() -> candidate.revoke(FROM.minusSeconds(1)));
      assertThatNullPointerException().isThrownBy(() -> candidate.revoke(null));
    }
  }

  @Test
  void accountRevokesOnlyTheNamedAssignment() {
    var target = assignment("w-1", null);
    var other = assignment("w-2", null);
    var account = active(target, other);

    account.revokeAssignment(target.id(), LATER);

    assertThat(account.assignments()).containsExactly(target.revoke(LATER), other);
    assertThat(account.version()).isEqualTo(4);
  }

  @Test
  void rejectedRevocationLeavesTheAccountUntouched() {
    var owned = assignment("w-1", null);
    var account = active(owned);
    var foreign = assignment("w-2", null);
    active(foreign);

    assertThatIllegalArgumentException()
        .isThrownBy(() -> account.revokeAssignment(foreign.id(), LATER))
        .withMessageContaining("does not belong");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> account.revokeAssignment(owned.id(), FROM.minusSeconds(1)));
    assertThatNullPointerException().isThrownBy(() -> account.revokeAssignment(null, LATER));
    assertThatNullPointerException().isThrownBy(() -> account.revokeAssignment(owned.id(), null));

    assertThat(account.assignments()).containsExactly(owned);
    assertThat(account.version()).isEqualTo(3);
  }

  @Test
  void sameRoleAndScopeCanBeGrantedAgainAfterRevocationOrExpiry() {
    var revoked = assignment("w-1", null).revoke(LATER);
    var expired = assignment("w-2", LATER);
    var account = active(revoked, expired);
    var again = assignment("w-1", null);
    var renewed = assignment("w-2", null);

    account.assign(again, LATER);
    account.assign(renewed, LATER);

    assertThat(account.activeAssignments(LATER)).containsExactly(again, renewed);
    assertThat(account.version()).isEqualTo(5);
  }

  private static IdentityAccount active(RoleAssignment... assignments) {
    return IdentityAccount.restore(
        UUID.randomUUID(),
        new OidcIdentity("https://issuer.example/oidc", "synthetic-staff"),
        IdentityChannel.STAFF,
        AccountStatus.ACTIVE,
        3,
        List.of(assignments));
  }

  private static RoleAssignment assignment(String ref, Instant validUntil) {
    return new RoleAssignment(
        UUID.randomUUID(),
        InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR,
        "WORKS",
        ref,
        FROM,
        validUntil,
        null,
        "synthetic-granter");
  }
}
