package ec.gob.sumak.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.StaffLoginClaims;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class ActivateStaffAtFirstLoginServiceTest {
  private static final String NATIONAL_ID = "9900000001";
  private static final String TOKEN = "synthetic-opaque-token";
  private static final OidcIdentity IDENTITY =
      new OidcIdentity("https://issuer.example/oidc", "subject-first-login");

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final StaffReference references =
      new StaffReference("synthetic-reference-key-0123456789".getBytes(StandardCharsets.UTF_8));
  private Optional<String> loginName = Optional.of(NATIONAL_ID);

  private UUID preRegister(String nationalId) {
    var account = IdentityAccount.preRegister(UUID.randomUUID());
    fakes.accounts.save(account, -1);
    fakes.personLinks.addStaffLink(
        account.id(),
        new StaffSubjectProof(
            references.of(nationalId), "gad-registry", "gad-registry", InstitutionalFakes.NOW));
    return account.id();
  }

  private ActivateStaffAtFirstLoginService activation() {
    return new ActivateStaffAtFirstLoginService(
        token -> loginName,
        references,
        fakes.accounts,
        fakes.personLinks,
        (eventId, accountId, kind, outcome, occurredAt, reasonCode) ->
            fakes.securityEvents.add(
                new InstitutionalFakes.SecurityEvent(
                    eventId, accountId, kind, outcome, occurredAt, reasonCode)),
        new IdentityTransaction() {
          @Override
          public <T> T required(Supplier<T> work) {
            return work.get();
          }
        },
        java.time.Clock.fixed(InstitutionalFakes.NOW, java.time.ZoneOffset.UTC),
        InstitutionalFakes.passThroughTelemetry());
  }

  @Test
  void firstLoginBindsTheSubjectAndActivatesWithoutRoles() {
    var id = preRegister(NATIONAL_ID);

    var caller = activation().activate(TOKEN, IDENTITY);

    assertThat(caller).contains(new AuthenticatedCaller(id, IdentityChannel.STAFF));
    var stored = fakes.accounts.get(id);
    assertThat(stored.status()).isEqualTo(AccountStatus.ACTIVE);
    assertThat(stored.oidcIdentity()).isEqualTo(IDENTITY);
    assertThat(stored.version()).isEqualTo(2);
    assertThat(stored.assignments()).isEmpty();
    assertThat(fakes.accounts.expectedVersions).containsExactly(-1L, 1L);
    assertThat(fakes.securityEvents)
        .singleElement()
        .satisfies(event -> assertThat(event.kind()).isEqualTo("STAFF_FIRST_LOGIN_ACTIVATED"));
  }

  @Test
  void firstLoginActivatesOnlyWhenVerifiedProviderClaimsContainStaffDirectoryRole() {
    var id = preRegister(NATIONAL_ID);
    StaffLoginClaims verifiedClaims = token -> loginName;
    var verifiedActivation =
        new ActivateStaffAtFirstLoginService(
            verifiedClaims,
            references,
            fakes.accounts,
            fakes.personLinks,
            (eventId, accountId, kind, outcome, occurredAt, reasonCode) ->
                fakes.securityEvents.add(
                    new InstitutionalFakes.SecurityEvent(
                        eventId, accountId, kind, outcome, occurredAt, reasonCode)),
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                return work.get();
              }
            },
            java.time.Clock.fixed(InstitutionalFakes.NOW, java.time.ZoneOffset.UTC),
            InstitutionalFakes.passThroughTelemetry());

    assertThat(verifiedActivation.activate(TOKEN, IDENTITY))
        .contains(new AuthenticatedCaller(id, IdentityChannel.STAFF));
    assertThat(fakes.accounts.get(id).status()).isEqualTo(AccountStatus.ACTIVE);
  }

  @Test
  void unknownNationalIdIsNotActivated() {
    preRegister(NATIONAL_ID);
    loginName = Optional.of("9900000099");

    assertThat(activation().activate(TOKEN, IDENTITY)).isEmpty();
    assertThat(fakes.securityEvents).isEmpty();
  }

  @Test
  void tokenWithoutAStaffLoginNameIsNotActivated() {
    preRegister(NATIONAL_ID);
    for (var name : new String[] {"", "admin", "99000000011", "99000000a1"}) {
      loginName = Optional.of(name);
      assertThat(activation().activate(TOKEN, IDENTITY)).isEmpty();
    }
    loginName = Optional.empty();
    assertThat(activation().activate(TOKEN, IDENTITY)).isEmpty();
  }

  @Test
  void anAlreadyActivatedAccountCannotBeActivatedAgainWithAnotherSubject() {
    preRegister(NATIONAL_ID);
    assertThat(activation().activate(TOKEN, IDENTITY)).isPresent();

    var other = new OidcIdentity("https://issuer.example/oidc", "other-subject");

    assertThat(activation().activate(TOKEN, other)).isEmpty();
  }

  @Test
  void authenticateActivatesThenRecognisesTheAccount() {
    var id = preRegister(NATIONAL_ID);
    var service =
        new AuthenticateCallerService(
            token -> IDENTITY,
            fakes.accounts,
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                return work.get();
              }
            },
            reason -> {},
            activation());

    assertThat(service.authenticate(TOKEN))
        .isEqualTo(new AuthenticatedCaller(id, IdentityChannel.STAFF));
    assertThat(service.authenticate(TOKEN))
        .isEqualTo(new AuthenticatedCaller(id, IdentityChannel.STAFF));
    assertThat(fakes.securityEvents).hasSize(1);
  }

  @Test
  void authenticateStillRejectsAnUnknownSubject() {
    preRegister(NATIONAL_ID);
    loginName = Optional.of("9900000099");
    var service =
        new AuthenticateCallerService(
            token -> IDENTITY,
            fakes.accounts,
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                return work.get();
              }
            },
            reason -> {},
            activation());

    assertThatThrownBy(() -> service.authenticate(TOKEN))
        .isInstanceOfSatisfying(
            AuthenticationFailedException.class,
            failure -> assertThat(failure.reason()).isEqualTo(Reason.ACCOUNT_NOT_AUTHORIZED));
  }
}
