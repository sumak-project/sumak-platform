package ec.gob.sumak.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class AuthenticateCallerServiceTest {
  private static final String TOKEN = "synthetic-opaque-token";

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final List<Reason> recorded = new ArrayList<>();
  private final List<String> presented = new ArrayList<>();
  private int transactionCalls;

  @ParameterizedTest
  @EnumSource(IdentityChannel.class)
  void mapsAnActiveAccountToItsIdAndChannel(IdentityChannel channel) {
    UUID id = UUID.randomUUID();
    fakes.accounts.put(id, channel, AccountStatus.ACTIVE, 1, List.of());

    var caller = service(returning(identityOf(id))).authenticate(TOKEN);

    assertThat(caller).isEqualTo(new AuthenticatedCaller(id, channel));
    assertThat(presented).containsExactly(TOKEN);
    assertThat(transactionCalls).isEqualTo(1);
    assertThat(recorded).isEmpty();
  }

  @Test
  void rejectsAnUnknownSubjectWithoutCreatingAnAccount() {
    var service = service(returning(new OidcIdentity("https://issuer.example/oidc", "unknown")));

    assertRejected(service, TOKEN, Reason.ACCOUNT_NOT_AUTHORIZED);
    assertThat(fakes.accounts.size()).isZero();
    assertThat(fakes.accounts.expectedVersions).isEmpty();
  }

  @Test
  void rejectsAKnownSubjectFromAnotherIssuer() {
    UUID id = fakes.accounts.add(AccountStatus.ACTIVE, 1);
    var foreign = new OidcIdentity("https://other.example/oidc", identityOf(id).subject());

    assertRejected(service(returning(foreign)), TOKEN, Reason.ACCOUNT_NOT_AUTHORIZED);
  }

  @ParameterizedTest
  @EnumSource(value = AccountStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "ACTIVE")
  void rejectsAnAccountThatIsNotActive(AccountStatus status) {
    UUID id = fakes.accounts.add(status, 1);

    assertRejected(service(returning(identityOf(id))), TOKEN, Reason.ACCOUNT_NOT_AUTHORIZED);
    assertThat(fakes.accounts.get(id).status()).isEqualTo(status);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   "})
  void rejectsAMissingTokenWithoutCallingTheProvider(String token) {
    var service = service(returning(new OidcIdentity("https://issuer.example/oidc", "unused")));

    assertRejected(service, token, Reason.MISSING_CREDENTIALS);
    assertThat(presented).isEmpty();
    assertThat(transactionCalls).isZero();
  }

  @ParameterizedTest
  @EnumSource(Reason.class)
  void recordsAProviderRejectionOnceAndDoesNotReadAccounts(Reason reason) {
    var failure = new AuthenticationFailedException(reason);
    var service =
        service(
            token -> {
              throw failure;
            });

    assertThatThrownBy(() -> service.authenticate(TOKEN)).isSameAs(failure);
    assertThat(recorded).containsExactly(reason);
    assertThat(transactionCalls).isZero();
  }

  @Test
  void infrastructureFailureIsPropagatedAndNotCountedAsRejection() {
    var failure = new IllegalStateException("synthetic database failure");
    var service =
        new AuthenticateCallerService(
            returning(new OidcIdentity("https://issuer.example/oidc", "synthetic")),
            fakes.accounts,
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                throw failure;
              }
            },
            recorded::add);

    assertThatThrownBy(() -> service.authenticate(TOKEN)).isSameAs(failure);
    assertThat(recorded).isEmpty();
  }

  private void assertRejected(AuthenticateCallerService service, String token, Reason reason) {
    assertThatThrownBy(() -> service.authenticate(token))
        .isInstanceOfSatisfying(
            AuthenticationFailedException.class,
            failure -> assertThat(failure.reason()).isEqualTo(reason))
        .hasNoCause();
    assertThat(recorded).containsExactly(reason);
  }

  private OidcIdentity identityOf(UUID id) {
    return fakes.accounts.get(id).oidcIdentity();
  }

  private IdentityProvider returning(OidcIdentity identity) {
    return token -> {
      presented.add(token);
      return identity;
    };
  }

  private AuthenticateCallerService service(IdentityProvider provider) {
    return new AuthenticateCallerService(
        provider,
        fakes.accounts,
        new IdentityTransaction() {
          @Override
          public <T> T required(Supplier<T> work) {
            transactionCalls++;
            return work.get();
          }
        },
        recorded::add);
  }
}
