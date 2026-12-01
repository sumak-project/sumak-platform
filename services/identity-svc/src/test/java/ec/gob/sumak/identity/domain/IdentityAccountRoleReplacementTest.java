package ec.gob.sumak.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentityAccountRoleReplacementTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant PAST = NOW.minusSeconds(3600);
  private static final Instant FUTURE = NOW.plusSeconds(3600);

  @Test
  void replacesEveryUnrevokedAssignmentInOneVersionStep() {
    var current = role(InstitutionalRole.SUPER_ADMINISTRATOR, PAST, null, null);
    var expired = role(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, PAST, NOW, null);
    var revoked = role(InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR, PAST, null, PAST);
    var scheduled =
        role(InstitutionalRole.SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION, FUTURE, null, null);
    var account = account(AccountStatus.ACTIVE, current, expired, revoked, scheduled);
    var next = role(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, NOW, null, null);

    account.replaceAssignments(List.of(next), NOW);

    assertThat(account.version()).isEqualTo(5);
    assertThat(account.assignments())
        .extracting(RoleAssignment::id, RoleAssignment::revokedAt)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(current.id(), NOW),
            org.assertj.core.groups.Tuple.tuple(expired.id(), NOW),
            org.assertj.core.groups.Tuple.tuple(revoked.id(), PAST),
            org.assertj.core.groups.Tuple.tuple(scheduled.id(), FUTURE),
            org.assertj.core.groups.Tuple.tuple(next.id(), null));
    assertThat(account.activeAssignments(NOW)).containsExactly(next);
    assertThat(account.activeAssignments(FUTURE)).containsExactly(next);
  }

  @Test
  void emptyRequestRevokesAllAndRegrantOfTheSameRoleAndScopeIsAllowed() {
    var first = role(InstitutionalRole.SUPER_ADMINISTRATOR, PAST, null, null);
    var account = account(AccountStatus.ACTIVE, first);
    var again = role(InstitutionalRole.SUPER_ADMINISTRATOR, NOW, null, null);

    account.replaceAssignments(List.of(again), NOW);
    assertThat(account.activeAssignments(NOW)).containsExactly(again);

    account.replaceAssignments(List.of(), NOW);
    assertThat(account.activeAssignments(NOW)).isEmpty();
    assertThat(account.assignments()).allMatch(a -> a.revokedAt() != null);
    assertThat(account.version()).isEqualTo(6);
  }

  @Test
  void sameRoleInDifferentScopesAndBackdatedOrScheduledPeriodsAreAccepted() {
    var account = account(AccountStatus.ACTIVE);
    var one = scoped("GEO", "a", PAST);
    var two = scoped("GEO", "b", FUTURE);
    var three = scoped("WORKS", "a", NOW);

    account.replaceAssignments(List.of(one, two, three), NOW);

    assertThat(account.activeAssignments(NOW)).containsExactly(one, three);
    assertThat(account.activeAssignments(FUTURE)).containsExactly(one, two, three);
  }

  @Test
  void invalidRequestsLeaveTheAccountUntouched() {
    var current = role(InstitutionalRole.SUPER_ADMINISTRATOR, PAST, null, null);
    var account = account(AccountStatus.ACTIVE, current);
    var role = InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
    var valid = role(role, NOW, null, null);
    List<List<RoleAssignment>> requests =
        List.of(
            List.of(valid, role(InstitutionalRole.CITIZEN, NOW, null, null)),
            List.of(role(role, PAST, NOW, null)),
            List.of(role(role, PAST, NOW.minusSeconds(1), null)),
            List.of(role(role, PAST, null, NOW)),
            List.of(valid, role(role, PAST, null, null)));

    for (var request : requests) {
      assertThatThrownBy(() -> account.replaceAssignments(request, NOW))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(account.assignments()).containsExactly(current);
    assertThat(account.version()).isEqualTo(4);
  }

  @Test
  void onlyActiveStaffAccountsAcceptAssignments() {
    for (var status : List.of(AccountStatus.PENDING, AccountStatus.SUSPENDED)) {
      assertThatThrownBy(() -> account(status).replaceAssignments(List.of(), NOW))
          .isInstanceOf(IllegalStateException.class);
    }
    var citizen =
        IdentityAccount.restore(
            UUID.randomUUID(),
            new OidcIdentity("https://issuer.example", "synthetic-citizen"),
            IdentityChannel.CITIZEN,
            AccountStatus.ACTIVE,
            0,
            List.of());
    assertThatThrownBy(() -> citizen.replaceAssignments(List.of(), NOW))
        .isInstanceOf(IllegalStateException.class);
    assertThat(citizen.version()).isZero();
  }

  @Test
  void activeAssignmentsFollowTheHalfOpenPeriodAndTheAccountStatus() {
    var bounded = role(InstitutionalRole.SUPER_ADMINISTRATOR, PAST, FUTURE, null);
    var revoked = role(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, PAST, null, NOW);
    var active = account(AccountStatus.ACTIVE, bounded, revoked);

    assertThat(active.activeAssignments(PAST.minusSeconds(1))).isEmpty();
    assertThat(active.activeAssignments(PAST)).containsExactly(bounded);
    assertThat(active.activeAssignments(FUTURE)).isEmpty();
    assertThat(account(AccountStatus.PENDING, bounded).activeAssignments(NOW)).isEmpty();
    assertThat(account(AccountStatus.SUSPENDED, bounded).activeAssignments(NOW)).isEmpty();
  }

  private static IdentityAccount account(AccountStatus status, RoleAssignment... assignments) {
    var all = new ArrayList<>(List.of(assignments));
    return IdentityAccount.restore(
        UUID.randomUUID(),
        new OidcIdentity("https://issuer.example", "synthetic-staff"),
        IdentityChannel.STAFF,
        status,
        4,
        all);
  }

  private static RoleAssignment role(
      InstitutionalRole role, Instant from, Instant until, Instant revokedAt) {
    return new RoleAssignment(
        UUID.randomUUID(), role, "GLOBAL", "GLOBAL", from, until, revokedAt, "granter-ref");
  }

  private static RoleAssignment scoped(String type, String ref, Instant from) {
    return new RoleAssignment(
        UUID.randomUUID(),
        InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR,
        type,
        ref,
        from,
        null,
        null,
        "granter-ref");
  }
}
