package ec.gob.sumak.works.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.CallerRejectedException;
import ec.gob.sumak.works.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.application.port.RoleGrant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class AuthorizeWorksAccessServiceTest {

  private static AuthorizeWorksAccessService answering(InstitutionalRole... roles) {
    var grants = List.of(roles).stream().map(role -> new RoleGrant(role, "GLOBAL")).toList();
    return new AuthorizeWorksAccessService(token -> new Caller(UUID.randomUUID(), grants));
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
        new AuthorizeWorksAccessService(
            ignored -> {
              throw new AssertionError("Identity must not be called");
            });

    rejected(() -> service.requireRead(token), Reason.UNAUTHENTICATED);
    rejected(() -> service.requirePublisher(token), Reason.UNAUTHENTICATED);
  }

  @Test
  void aCallerWithoutInstitutionalRolesCanDoNothing() {
    rejected(() -> answering().requireRead("t"), Reason.PERMISSION_DENIED);
    rejected(() -> answering().requirePublisher("t"), Reason.PERMISSION_DENIED);
  }

  @ParameterizedTest
  @EnumSource(
      value = InstitutionalRole.class,
      mode = EnumSource.Mode.EXCLUDE,
      names = "WORKS_AND_FINANCE_ADMINISTRATOR")
  void otherRolesMayReadButNeverPublish(InstitutionalRole role) {
    assertThat(answering(role).requireRead("t")).isNotNull();
    rejected(() -> answering(role).requirePublisher("t"), Reason.PERMISSION_DENIED);
  }
}
