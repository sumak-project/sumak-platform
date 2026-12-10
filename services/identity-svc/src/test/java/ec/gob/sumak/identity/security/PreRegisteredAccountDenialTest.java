package ec.gob.sumak.identity.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** A pre-registered account has no subject and no roles, so it can neither sign in nor act. */
class PreRegisteredAccountDenialTest {

  private final InstitutionalFakes fakes = new InstitutionalFakes();

  @Test
  void myAdminIdentityDeniesAPreRegisteredAccount() {
    var account = IdentityAccount.preRegister(UUID.randomUUID());
    fakes.accounts.save(account, -1);

    assertThatThrownBy(() -> fakes.myAdminIdentityService().get(account.id()))
        .isInstanceOf(AuthorizationDeniedException.class);
  }

  @Test
  void preRegisteredAccountCannotAuthenticateEvenWithAValidToken() {
    var account = IdentityAccount.preRegister(UUID.randomUUID());
    fakes.accounts.save(account, -1);
    var failures = new ArrayList<AuthenticationFailedException.Reason>();
    var service =
        new AuthenticateCallerService(
            token -> new OidcIdentity("https://issuer.example/oidc", "synthetic-subject"),
            fakes.accounts,
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                return work.get();
              }
            },
            failures::add);

    assertThatThrownBy(() -> service.authenticate("synthetic-token"))
        .isInstanceOfSatisfying(
            AuthenticationFailedException.class,
            failure ->
                assertThat(failure.reason())
                    .isEqualTo(AuthenticationFailedException.Reason.ACCOUNT_NOT_AUTHORIZED));
    assertThat(failures)
        .isEqualTo(List.of(AuthenticationFailedException.Reason.ACCOUNT_NOT_AUTHORIZED));
  }

  @Test
  void roleAssignmentToAPreRegisteredAccountIsRefused() {
    var target = IdentityAccount.preRegister(UUID.randomUUID());
    fakes.accounts.save(target, -1);

    assertThat(fakes.accounts.existsByOidcIdentity(new OidcIdentity("https://i.example", "s")))
        .isFalse();
    assertThat(fakes.accounts.get(target.id()).activeAssignments(InstitutionalFakes.NOW)).isEmpty();
  }
}
