package ec.gob.sumak.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdentityAccountPreRegistrationTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

  private final IdentityAccount account = IdentityAccount.preRegister(UUID.randomUUID());

  @Test
  void startsAsPreRegisteredStaffWithoutRolesOrOidcIdentity() {
    assertThat(account.channel()).isEqualTo(IdentityChannel.STAFF);
    assertThat(account.status()).isEqualTo(AccountStatus.PRE_REGISTERED);
    assertThat(account.version()).isEqualTo(IdentityAccount.INITIAL_VERSION).isEqualTo(1);
    assertThat(account.assignments()).isEmpty();
    assertThat(account.hasOidcIdentity()).isFalse();
    assertThat(account.activeAssignments(NOW)).isEmpty();
  }

  @Test
  void oidcIdentityIsUnavailable() {
    assertThatThrownBy(account::oidcIdentity).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void cannotBeActivatedSuspendedOrReactivated() {
    assertThatThrownBy(account::activate).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(account::suspend).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(account::reactivate).isInstanceOf(IllegalStateException.class);
    assertThat(account.status()).isEqualTo(AccountStatus.PRE_REGISTERED);
    assertThat(account.version()).isEqualTo(1);
  }

  @Test
  void cannotReceiveRoles() {
    var assignment =
        new RoleAssignment(
            UUID.randomUUID(),
            InstitutionalRole.SUPER_ADMINISTRATOR,
            "GLOBAL",
            "GLOBAL",
            NOW.minusSeconds(60),
            null,
            null,
            "granter-ref");

    assertThatThrownBy(() -> account.assign(assignment, NOW))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> account.replaceAssignments(java.util.List.of(assignment), NOW))
        .isInstanceOf(IllegalStateException.class);
    assertThat(account.assignments()).isEmpty();
  }

  @Test
  void isNeverAuthorized() {
    for (var role : InstitutionalRole.values()) {
      assertThat(account.isAuthorized(role, "GLOBAL", "GLOBAL", NOW)).isFalse();
      assertThat(account.holdsActiveRole(role, NOW)).isFalse();
    }
  }

  @Test
  void restoreWithoutIdentityIsOnlyAllowedForPreRegistered() {
    assertThatThrownBy(
            () ->
                IdentityAccount.restore(
                    UUID.randomUUID(),
                    null,
                    IdentityChannel.STAFF,
                    AccountStatus.ACTIVE,
                    1,
                    java.util.List.of()))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void firstLoginBindsTheSubjectAndActivates() {
    var identity = new OidcIdentity("https://issuer.example/oidc", "subject");

    account.activateAtFirstLogin(identity);

    assertThat(account.status()).isEqualTo(AccountStatus.ACTIVE);
    assertThat(account.oidcIdentity()).isEqualTo(identity);
    assertThat(account.version()).isEqualTo(IdentityAccount.INITIAL_VERSION + 1);
  }

  @Test
  void onlyAPreRegisteredAccountCanActivateAtFirstLogin() {
    var identity = new OidcIdentity("https://issuer.example/oidc", "subject");
    account.activateAtFirstLogin(identity);

    assertThatThrownBy(() -> account.activateAtFirstLogin(identity))
        .isInstanceOf(IllegalStateException.class);
  }
}
