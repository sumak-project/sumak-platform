package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.application.port.Caller;
import ec.gob.sumak.config.application.port.CallerRejectedException;
import ec.gob.sumak.config.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.config.application.port.InstitutionalRole;
import ec.gob.sumak.config.application.port.RoleGrant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class AuthorizeConfigAccessServiceTest {

  private static final UUID ACCOUNT = new UUID(0, 9);

  private static AuthorizeConfigAccessService with(InstitutionalRole... roles) {
    var grants = List.of(roles).stream().map(role -> new RoleGrant(role, "GLOBAL")).toList();
    return new AuthorizeConfigAccessService(token -> new Caller(ACCOUNT, grants));
  }

  @ParameterizedTest
  @EnumSource(InstitutionalRole.class)
  void anyInstitutionalRoleMayRead(InstitutionalRole role) {
    assertThatCode(() -> with(role).requireRead("token")).doesNotThrowAnyException();
  }

  @ParameterizedTest
  @EnumSource(
      value = InstitutionalRole.class,
      mode = EnumSource.Mode.EXCLUDE,
      names = "SUPER_ADMINISTRATOR")
  void onlyTheSuperAdministratorMayUpdate(InstitutionalRole role) {
    assertRejected(() -> with(role).requireAgeThresholdUpdate("token"), Reason.PERMISSION_DENIED);
  }

  @Test
  void theSuperAdministratorMayUpdate() {
    assertThat(with(InstitutionalRole.SUPER_ADMINISTRATOR).requireAgeThresholdUpdate("token"))
        .isEqualTo(ACCOUNT);
  }

  @Test
  void aCallerWithoutRolesIsDenied() {
    assertRejected(() -> with().requireRead("token"), Reason.PERMISSION_DENIED);
    assertRejected(() -> with().requireAgeThresholdUpdate("token"), Reason.PERMISSION_DENIED);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "  "})
  void aMissingTokenIsRejectedWithoutAskingIdentity(String token) {
    var service =
        new AuthorizeConfigAccessService(
            asked -> {
              throw new AssertionError("Identity must not be asked");
            });

    assertRejected(() -> service.requireRead(token), Reason.UNAUTHENTICATED);
  }

  private static void assertRejected(Runnable call, Reason reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            CallerRejectedException.class,
            rejected -> assertThat(rejected.reason()).isEqualTo(reason));
  }
}
