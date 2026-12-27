package ec.gob.sumak.budget.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CallerRejectedException;
import ec.gob.sumak.budget.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.budget.application.port.InstitutionalRole;
import ec.gob.sumak.budget.application.port.RoleGrant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class AuthorizeBudgetAccessServiceTest {

  private static AuthorizeBudgetAccessService answering(InstitutionalRole role, String scope) {
    return new AuthorizeBudgetAccessService(
        token -> new Caller(UUID.randomUUID(), List.of(new RoleGrant(role, scope))));
  }

  private static void rejected(Runnable call, Reason reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            CallerRejectedException.class,
            failure -> assertThat(failure.reason()).isEqualTo(reason));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = "  ")
  void aMissingTokenNeverReachesIdentity(String token) {
    var service =
        new AuthorizeBudgetAccessService(
            ignored -> {
              throw new AssertionError("Identity must not be called");
            });

    rejected(() -> service.requireRead(token), Reason.UNAUTHENTICATED);
    rejected(() -> service.requireWriter(token), Reason.UNAUTHENTICATED);
  }

  @Test
  void aCallerWithoutInstitutionalRolesCanDoNothing() {
    var none = new AuthorizeBudgetAccessService(token -> new Caller(UUID.randomUUID(), List.of()));

    rejected(() -> none.requireRead("t"), Reason.PERMISSION_DENIED);
    rejected(() -> none.requireWriter("t"), Reason.PERMISSION_DENIED);
  }

  @ParameterizedTest
  @EnumSource(
      value = InstitutionalRole.class,
      mode = EnumSource.Mode.EXCLUDE,
      names = "WORKS_AND_FINANCE_ADMINISTRATOR")
  void otherRolesMayReadButNeverWrite(InstitutionalRole role) {
    assertThat(answering(role, "GLOBAL").requireRead("t")).isNotNull();
    rejected(() -> answering(role, "GLOBAL").requireWriter("t"), Reason.PERMISSION_DENIED);
  }

  @Test
  void writingNeedsTheFinanceRoleScopedGlobal() {
    var role = InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;

    assertThat(answering(role, "GLOBAL").requireWriter("t")).isNotNull();
    rejected(
        () -> answering(role, "GEO:" + UUID.randomUUID()).requireWriter("t"),
        Reason.PERMISSION_DENIED);
  }
}
