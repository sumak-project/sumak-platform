package ec.gob.sumak.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** SCRUM-61 — account status transition guards and role holding. Synthetic data only. */
class IdentityAccountStatusTransitionTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

  @Test
  void pendingCanOnlyBeActivated() {
    assertRejected(AccountStatus.PENDING, IdentityAccount::suspend);
    assertRejected(AccountStatus.PENDING, IdentityAccount::reactivate);
    assertAccepted(AccountStatus.PENDING, IdentityAccount::activate, AccountStatus.ACTIVE);
  }

  @Test
  void activeCanOnlyBeSuspended() {
    assertRejected(AccountStatus.ACTIVE, IdentityAccount::activate);
    assertRejected(AccountStatus.ACTIVE, IdentityAccount::reactivate);
    assertAccepted(AccountStatus.ACTIVE, IdentityAccount::suspend, AccountStatus.SUSPENDED);
  }

  @Test
  void suspendedCanOnlyBeReactivated() {
    assertRejected(AccountStatus.SUSPENDED, IdentityAccount::activate);
    assertRejected(AccountStatus.SUSPENDED, IdentityAccount::suspend);
    assertAccepted(AccountStatus.SUSPENDED, IdentityAccount::reactivate, AccountStatus.ACTIVE);
  }

  @Test
  void holdsActiveRoleInAnyScopeOnlyWhileAccountAndAssignmentAreActive() {
    var assignment =
        new RoleAssignment(
            UUID.randomUUID(),
            InstitutionalRole.SUPER_ADMINISTRATOR,
            "municipality",
            "mun-001",
            NOW,
            NOW.plusSeconds(60),
            null,
            "granter-ref");
    var active = account(AccountStatus.ACTIVE, List.of(assignment));

    assertThat(active.holdsActiveRole(InstitutionalRole.SUPER_ADMINISTRATOR, NOW)).isTrue();
    assertThat(active.holdsActiveRole(InstitutionalRole.CITIZEN, NOW)).isFalse();
    assertThat(active.holdsActiveRole(InstitutionalRole.SUPER_ADMINISTRATOR, NOW.minusSeconds(1)))
        .isFalse();
    assertThat(active.holdsActiveRole(InstitutionalRole.SUPER_ADMINISTRATOR, NOW.plusSeconds(60)))
        .isFalse();
    for (var status : List.of(AccountStatus.PENDING, AccountStatus.SUSPENDED)) {
      assertThat(
              account(status, List.of(assignment))
                  .holdsActiveRole(InstitutionalRole.SUPER_ADMINISTRATOR, NOW))
          .as(status.name())
          .isFalse();
    }
  }

  private static void assertAccepted(
      AccountStatus from, Consumer<IdentityAccount> transition, AccountStatus to) {
    var account = account(from, List.of());
    transition.accept(account);
    assertThat(account.status()).isEqualTo(to);
    assertThat(account.version()).isEqualTo(6);
  }

  private static void assertRejected(AccountStatus from, Consumer<IdentityAccount> transition) {
    var account = account(from, List.of());
    assertThatThrownBy(() -> transition.accept(account))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(from.name());
    assertThat(account.status()).isEqualTo(from);
    assertThat(account.version()).isEqualTo(5);
  }

  private static IdentityAccount account(AccountStatus status, List<RoleAssignment> assignments) {
    return IdentityAccount.restore(
        UUID.randomUUID(),
        new OidcIdentity("https://issuer.example/oidc", "synthetic-staff"),
        IdentityChannel.STAFF,
        status,
        5,
        assignments);
  }
}
