package ec.gob.sumak.identity.application;

import static ec.gob.sumak.identity.application.InstitutionalFakes.NOW;
import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.IdentityAlreadyLinkedException;
import ec.gob.sumak.identity.application.port.StaffSubjectNotProvisionedException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** SCRUM-66: linking an already provisioned institutional subject. Synthetic data only. */
class LinkInstitutionalUserServiceTest {

  private static final String ISSUER = "https://issuer.example/oidc";
  private static final String SUBJECT = "synthetic-staff-123";
  private static final InstitutionalScope SCOPE = InstitutionalScope.parse("WORKS:w-1");

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private LinkInstitutionalUserService service;
  private UUID admin;

  @BeforeEach
  void setUp() {
    admin = fakes.accounts.add(AccountStatus.ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "staff-ref-1");
    service = fakes.linkService();
  }

  @Test
  void rejectsNullCollaborators() {
    var clock = Clock.systemUTC();
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                new LinkInstitutionalUserService(
                    null, null, null, null, null, null, null, clock, null));
    assertThatNullPointerException()
        .isThrownBy(
            () ->
                new LinkInstitutionalUserService(
                    fakes.accounts,
                    fakes.personLinks,
                    null,
                    fakes.receipts,
                    null,
                    null,
                    null,
                    clock,
                    null))
        .withMessage("directory");
    assertThatNullPointerException().isThrownBy(() -> service.link(null));
  }

  @Test
  void linkReturnsAccountRefStatusAndVersionAndPersistsPendingStaffAccount() {
    var result = service.link(command(SUBJECT));

    assertThat(result.accountRef()).isNotNull().isNotEqualTo(admin);
    assertThat(result.status()).isEqualTo(AccountStatus.PENDING);
    assertThat(result.version()).isEqualTo(1);
    assertThat(result.roles())
        .singleElement()
        .satisfies(
            role -> {
              assertThat(role.role()).isEqualTo(WORKS_AND_FINANCE_ADMINISTRATOR);
              assertThat(role.scopeType()).isEqualTo("WORKS");
              assertThat(role.scopeRef()).isEqualTo("w-1");
              assertThat(role.validFrom()).isEqualTo(NOW);
              assertThat(role.validUntil()).isNull();
              assertThat(role.revokedAt()).isNull();
              assertThat(role.grantedByRef()).isEqualTo(admin.toString());
            });

    var saved = fakes.accounts.get(result.accountRef());
    assertThat(saved.channel()).isEqualTo(IdentityChannel.STAFF);
    assertThat(saved.status()).isEqualTo(AccountStatus.PENDING);
    assertThat(saved.oidcIdentity()).isEqualTo(new OidcIdentity(ISSUER, SUBJECT));
    assertThat(saved.assignments()).containsExactlyElementsOf(result.roles());
    assertThat(fakes.accounts.expectedVersions).containsExactly(-1L);

    assertThat(fakes.personLinks.stored).containsOnlyKeys(result.accountRef());
    assertThat(fakes.personLinks.stored.get(result.accountRef()).staffDirectoryRef())
        .isEqualTo("staff-ref-1");
  }

  @Test
  void linkRecordsSecurityEventAndOutboxFactWithoutSubjectData() {
    var result = service.link(command(SUBJECT));

    assertThat(fakes.securityEvents)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.accountId()).isEqualTo(result.accountRef());
              assertThat(event.kind()).isEqualTo("IDENTITY_LINKED");
              assertThat(event.outcome()).isEqualTo("SUCCESS");
              assertThat(event.occurredAt()).isEqualTo(NOW);
              assertThat(event.reasonCode()).isNull();
            });
    assertThat(fakes.events)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.type()).isEqualTo("IdentityLinked");
              assertThat(event.schemaVersion()).isEqualTo(1);
              assertThat(event.aggregateRef()).isEqualTo(result.accountRef());
              assertThat(event.aggregateVersion()).isEqualTo(1);
              assertThat(event.occurredAt()).isEqualTo(NOW);
              assertThat(event.payload())
                  .containsOnlyKeys("accountRef", "channel", "status", "version")
                  .containsEntry("accountRef", result.accountRef().toString())
                  .containsEntry("channel", "ADMIN_WEB")
                  .containsEntry("status", "PENDING")
                  .containsEntry("version", "1");
              assertThat(event.payload().toString()).doesNotContain(SUBJECT, ISSUER);
            });
    assertThat(fakes.receipts.results.values())
        .singleElement()
        .satisfies(
            receipt -> {
              assertThat(receipt.resourceRef()).isEqualTo(result.accountRef());
              assertThat(receipt.toString()).doesNotContain(SUBJECT, ISSUER);
            });
  }

  @Test
  void initialRoleHasNoEffectUntilTheAccountIsActivated() {
    var result = service.link(command(SUBJECT, SUPER_ADMINISTRATOR, UUID.randomUUID()));
    var pending = fakes.accounts.get(result.accountRef());

    assertThat(pending.activeAssignments(NOW)).isEmpty();
    assertThat(pending.holdsActiveRole(SUPER_ADMINISTRATOR, NOW)).isFalse();
    assertThat(pending.isAuthorized(SUPER_ADMINISTRATOR, "WORKS", "w-1", NOW)).isFalse();

    pending.activate();

    assertThat(pending.activeAssignments(NOW))
        .extracting(RoleAssignment::role)
        .containsExactly(SUPER_ADMINISTRATOR);
    assertThat(pending.isAuthorized(SUPER_ADMINISTRATOR, "WORKS", "w-1", NOW)).isTrue();
  }

  @Test
  void unprovenSubjectIsRejectedAndNothingIsPersisted() {
    assertThatThrownBy(() -> service.link(command("synthetic-unknown")))
        .isInstanceOf(StaffSubjectNotProvisionedException.class)
        .hasMessage("staff subject is not provisioned")
        .hasNoCause();

    assertNothingPersisted();
  }

  @Test
  void subjectProvenUnderAnotherIssuerIsRejected() {
    var other =
        new LinkInstitutionalUserCommand(
            admin,
            "https://other-issuer.example/oidc",
            SUBJECT,
            WORKS_AND_FINANCE_ADMINISTRATOR,
            SCOPE,
            0,
            UUID.randomUUID());

    assertThatThrownBy(() -> service.link(other))
        .isInstanceOf(StaffSubjectNotProvisionedException.class);

    assertNothingPersisted();
  }

  @Test
  void duplicateOidcIdentityIsRejectedBeforeAskingTheDirectory() {
    service.link(command(SUBJECT));
    int directoryCalls = fakes.staffDirectory.calls;

    assertThatThrownBy(() -> service.link(command(SUBJECT)))
        .isInstanceOf(IdentityAlreadyLinkedException.class)
        .hasMessage("identity is already linked");

    assertThat(fakes.staffDirectory.calls).isEqualTo(directoryCalls);
    assertSingleLink();
  }

  @Test
  void duplicateStaffDirectoryRefIsRejected() {
    service.link(command(SUBJECT));
    fakes.staffDirectory.provision(ISSUER, "synthetic-alias", "staff-ref-1");

    assertThatThrownBy(() -> service.link(command("synthetic-alias")))
        .isInstanceOf(IdentityAlreadyLinkedException.class)
        .hasMessageNotContaining("synthetic-alias");

    assertSingleLink();
  }

  @Test
  void malformedRequestsAreRejected() {
    String tooLong = "a".repeat(256);
    for (String invalid : new String[] {"", "   ", tooLong}) {
      assertThatThrownBy(() -> build(invalid, SUBJECT, WORKS_AND_FINANCE_ADMINISTRATOR, 0))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("issuer is blank or too long");
      assertThatThrownBy(() -> build(ISSUER, invalid, WORKS_AND_FINANCE_ADMINISTRATOR, 0))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("staffSubject is blank or too long");
    }
    assertThatThrownBy(() -> build(ISSUER, SUBJECT, InstitutionalRole.CITIZEN, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("CITIZEN");
    for (long version : new long[] {-1, 1}) {
      assertThatThrownBy(() -> build(ISSUER, SUBJECT, WORKS_AND_FINANCE_ADMINISTRATOR, version))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("expectedVersion");
    }
  }

  @Test
  void identityTextOfExactly255CharactersIsAccepted() {
    String max = "a".repeat(255);

    var command = build(max, max, WORKS_AND_FINANCE_ADMINISTRATOR, 0);

    assertThat(command.issuer()).hasSize(255);
    assertThat(command.staffSubject()).hasSize(255);
  }

  @Test
  void nullFieldsAreRejected() {
    var role = WORKS_AND_FINANCE_ADMINISTRATOR;
    var id = UUID.randomUUID();
    assertThatNullPointerException()
        .isThrownBy(
            () -> new LinkInstitutionalUserCommand(null, ISSUER, SUBJECT, role, SCOPE, 0, id));
    assertThatNullPointerException()
        .isThrownBy(
            () -> new LinkInstitutionalUserCommand(admin, null, SUBJECT, role, SCOPE, 0, id));
    assertThatNullPointerException()
        .isThrownBy(
            () -> new LinkInstitutionalUserCommand(admin, ISSUER, null, role, SCOPE, 0, id));
    assertThatNullPointerException()
        .isThrownBy(
            () -> new LinkInstitutionalUserCommand(admin, ISSUER, SUBJECT, null, SCOPE, 0, id));
    assertThatNullPointerException()
        .isThrownBy(
            () -> new LinkInstitutionalUserCommand(admin, ISSUER, SUBJECT, role, null, 0, id));
    assertThatNullPointerException()
        .isThrownBy(
            () -> new LinkInstitutionalUserCommand(admin, ISSUER, SUBJECT, role, SCOPE, 0, null));
  }

  private LinkInstitutionalUserCommand command(String subject) {
    return command(subject, WORKS_AND_FINANCE_ADMINISTRATOR, UUID.randomUUID());
  }

  private LinkInstitutionalUserCommand command(
      String subject, InstitutionalRole role, UUID commandId) {
    return new LinkInstitutionalUserCommand(admin, ISSUER, subject, role, SCOPE, 0, commandId);
  }

  private LinkInstitutionalUserCommand build(
      String issuer, String subject, InstitutionalRole role, long expectedVersion) {
    return new LinkInstitutionalUserCommand(
        admin, issuer, subject, role, SCOPE, expectedVersion, UUID.randomUUID());
  }

  private void assertNothingPersisted() {
    assertThat(fakes.accounts.size()).isEqualTo(1); // the actor only
    assertThat(fakes.accounts.expectedVersions).isEmpty();
    assertThat(fakes.personLinks.stored).isEmpty();
    assertThat(fakes.securityEvents).isEmpty();
    assertThat(fakes.events).isEmpty();
    assertThat(fakes.receipts.results).isEmpty();
  }

  private void assertSingleLink() {
    assertThat(fakes.accounts.size()).isEqualTo(2);
    assertThat(fakes.personLinks.stored).hasSize(1);
    assertThat(fakes.securityEvents).hasSize(1);
    assertThat(fakes.events).hasSize(1);
    assertThat(fakes.receipts.results).hasSize(1);
  }
}
