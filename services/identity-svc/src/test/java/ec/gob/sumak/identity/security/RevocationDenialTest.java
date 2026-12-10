package ec.gob.sumak.identity.security;

import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.AccountStatus.ACTIVE;
import static ec.gob.sumak.identity.domain.AccountStatus.SUSPENDED;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.AssignInstitutionalRolesCommand;
import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusCommand;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * SCRUM-62 / RF-AUTH-17: local denial applies on the next request, even when the provider does not
 * confirm the termination. Synthetic data only.
 */
class RevocationDenialTest {

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final UUID admin = fakes.accounts.add(ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));
  private final UUID target = fakes.accounts.add(ACTIVE, 1, assignment(SUPER_ADMINISTRATOR));

  @Test
  void suspendedAccountIsRejectedOnTheNextRequestWithAStillValidToken() {
    var authentication = authenticationOf(fakes.accounts.get(target).oidcIdentity());
    assertThat(authentication.authenticate("synthetic-token").accountId()).isEqualTo(target);
    fakes.sessions.failing = true;

    assertThatThrownBy(
            () ->
                fakes
                    .statusService()
                    .setStatus(
                        new SetInstitutionalUserStatusCommand(
                            admin, target, SUSPENDED, "POLICY_REVIEW", 1, UUID.randomUUID())))
        .isInstanceOf(ProviderSessionTerminationException.class);

    assertThatThrownBy(() -> authentication.authenticate("synthetic-token"))
        .isInstanceOf(AuthenticationFailedException.class);
  }

  @Test
  void revokedRoleIsDeniedOnTheNextRequest() {
    var identity = fakes.myAdminIdentityService();
    assertThat(identity.get(target).effectiveActions()).isNotEmpty();
    fakes.sessions.failing = true;

    assertThatThrownBy(
            () ->
                fakes
                    .assignService()
                    .assign(
                        new AssignInstitutionalRolesCommand(
                            admin, target, List.of(), 1, UUID.randomUUID())))
        .isInstanceOf(ProviderSessionTerminationException.class);

    assertThatThrownBy(
            () ->
                fakes
                    .assignService()
                    .assign(
                        new AssignInstitutionalRolesCommand(
                            target, admin, List.of(), 0, UUID.randomUUID())))
        .isInstanceOf(AuthorizationDeniedException.class);
    assertThat(fakes.accounts.get(admin).version()).isZero();
    assertThat(identity.get(target).effectiveActions()).isEmpty();
  }

  private AuthenticateCallerService authenticationOf(OidcIdentity identity) {
    return new AuthenticateCallerService(
        token -> identity,
        fakes.accounts,
        new IdentityTransaction() {
          @Override
          public <T> T required(Supplier<T> work) {
            return work.get();
          }
        },
        reason -> {});
  }
}
