package ec.gob.sumak.identity.application;

import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.AccountStatus.ACTIVE;
import static ec.gob.sumak.identity.domain.AccountStatus.PENDING;
import static ec.gob.sumak.identity.domain.AccountStatus.SUSPENDED;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.IdempotencyConflictException;
import ec.gob.sumak.identity.application.port.IdentityAlreadyLinkedException;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.application.port.StaffSubjectNotProvisionedException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * SCRUM-74 / RF-AUTH-14, 17 and 18: reactivation, linking changes, command retry and provider
 * session termination across successive commands. Synthetic data only.
 */
class IdentityCommandTransitionTest {

  private static final String ISSUER = "https://issuer.example/oidc";
  private static final String SUBJECT = "synthetic-staff";

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final UUID admin = fakes.accounts.add(ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));

  @Test
  void reactivationReturnsTheRetainedRolesAndAnnouncesNoFact() {
    var role = assignment(WORKS_AND_FINANCE_ADMINISTRATOR);
    UUID target = fakes.accounts.add(SUSPENDED, 2, role);

    var result = fakes.statusService().setStatus(status(target, ACTIVE, 2, UUID.randomUUID()));

    assertThat(result)
        .isEqualTo(new InstitutionalUserStatusResult(target, ACTIVE, List.of(role), 3));
    assertThat(fakes.accounts.get(target).activeAssignments(InstitutionalFakes.NOW))
        .containsExactly(role);
    assertThat(fakes.events).isEmpty();
    assertThat(fakes.sessions.terminated).isEmpty();
  }

  @Test
  void replayedReactivationDoesNotUndoALaterSuspension() {
    UUID target = fakes.accounts.add(SUSPENDED, 2);
    var service = fakes.statusService();
    var reactivate = status(target, ACTIVE, 2, UUID.randomUUID());
    var first = service.setStatus(reactivate);
    service.setStatus(status(target, SUSPENDED, 3, UUID.randomUUID()));

    assertThat(service.setStatus(reactivate)).isEqualTo(first);

    assertThat(fakes.accounts.get(target).status()).isEqualTo(SUSPENDED);
    assertThat(fakes.accounts.expectedVersions).containsExactly(2L, 3L);
    assertThat(fakes.sessions.terminated).hasSize(1);
  }

  @Test
  void replayedSuspensionEndsSessionsAgainAfterALaterReactivation() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var service = fakes.statusService();
    var suspend = status(target, SUSPENDED, 1, UUID.randomUUID());
    service.setStatus(suspend);
    service.setStatus(status(target, ACTIVE, 2, UUID.randomUUID()));

    service.setStatus(suspend);

    var identity = fakes.accounts.get(target).oidcIdentity();
    assertThat(fakes.sessions.terminated).containsExactly(identity, identity);
    assertThat(fakes.accounts.get(target).status()).isEqualTo(ACTIVE);
    assertThat(fakes.sessions.callsInsideTransaction).isZero();
  }

  @Test
  void conflictingStatusCommandReusingAKeyNeverReachesTheProvider() {
    UUID target = fakes.accounts.add(SUSPENDED, 2);
    var service = fakes.statusService();
    UUID commandId = UUID.randomUUID();
    service.setStatus(status(target, ACTIVE, 2, commandId));

    assertThatThrownBy(() -> service.setStatus(status(target, SUSPENDED, 3, commandId)))
        .isInstanceOf(IdempotencyConflictException.class);

    assertThat(fakes.sessions.terminated).isEmpty();
    assertThat(fakes.accounts.get(target).status()).isEqualTo(ACTIVE);
  }

  @Test
  void rejectedStatusCommandDoesNotConsumeItsKey() {
    UUID target = fakes.accounts.add(ACTIVE, 4);
    var service = fakes.statusService();
    UUID commandId = UUID.randomUUID();
    assertThatThrownBy(() -> service.setStatus(status(target, SUSPENDED, 3, commandId)))
        .isInstanceOf(OptimisticConcurrencyException.class);

    var result = service.setStatus(status(target, SUSPENDED, 4, commandId));

    assertThat(result.version()).isEqualTo(5);
    assertThat(fakes.receipts.results).hasSize(1);
    assertThat(fakes.sessions.terminated).hasSize(1);
  }

  @Test
  void rejectedRoleReplacementDoesNotConsumeItsKey() {
    UUID target = fakes.accounts.add(ACTIVE, 4);
    var service = fakes.assignService();
    UUID commandId = UUID.randomUUID();
    assertThatThrownBy(() -> service.assign(roles(target, 3, commandId)))
        .isInstanceOf(OptimisticConcurrencyException.class);

    assertThat(service.assign(roles(target, 4, commandId)).version()).isEqualTo(5);
    assertThat(fakes.receipts.results).hasSize(1);
    assertThat(fakes.sessions.terminated).hasSize(1);
  }

  @Test
  void conflictingRoleCommandReusingAKeyNeverReachesTheProvider() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var service = fakes.assignService();
    UUID commandId = UUID.randomUUID();
    service.assign(roles(target, 1, commandId));

    assertThatThrownBy(() -> service.assign(roles(target, 2, commandId)))
        .isInstanceOf(IdempotencyConflictException.class);

    assertThat(fakes.sessions.terminated).hasSize(1);
    assertThat(fakes.accounts.get(target).version()).isEqualTo(2);
  }

  @Test
  void replayedRoleReplacementEndsSessionsAgainWithoutRestoringItsRoles() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var service = fakes.assignService();
    var grant =
        new AssignInstitutionalRolesCommand(
            admin,
            target,
            List.of(
                new RoleScope(
                    WORKS_AND_FINANCE_ADMINISTRATOR,
                    InstitutionalScope.parse("GLOBAL"),
                    null,
                    null)),
            1,
            UUID.randomUUID());
    service.assign(grant);
    service.assign(roles(target, 2, UUID.randomUUID()));

    service.assign(grant);

    assertThat(fakes.accounts.get(target).activeAssignments(InstitutionalFakes.NOW)).isEmpty();
    assertThat(fakes.sessions.terminated).hasSize(3);
  }

  @Test
  void unprovenLinkCanBeRetriedWithTheSameKeyOnceProvisioned() {
    var service = fakes.linkService();
    var command = link(ISSUER, UUID.randomUUID());
    assertThatThrownBy(() -> service.link(command))
        .isInstanceOf(StaffSubjectNotProvisionedException.class);
    assertThat(fakes.receipts.results).isEmpty();
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "staff-ref-1");

    var result = service.link(command);

    assertThat(result.status()).isEqualTo(PENDING);
    assertThat(fakes.receipts.results).hasSize(1);
    assertThat(fakes.personLinks.stored).containsOnlyKeys(result.accountRef());
  }

  @Test
  void linkedIdentityStaysLinkedWhateverTheAccountStatus() {
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "staff-ref-1");
    var links = fakes.linkService();
    UUID account = links.link(link(ISSUER, UUID.randomUUID())).accountRef();
    var statuses = fakes.statusService();

    assertAlreadyLinked(links);
    statuses.setStatus(status(account, ACTIVE, 1, UUID.randomUUID()));
    assertAlreadyLinked(links);
    statuses.setStatus(status(account, SUSPENDED, 2, UUID.randomUUID()));
    assertAlreadyLinked(links);

    assertThat(fakes.personLinks.stored).containsOnlyKeys(account);
    assertThat(fakes.accounts.get(account).status()).isEqualTo(SUSPENDED);
  }

  @Test
  void sameSubjectFromAnotherIssuerIsADistinctLink() {
    String otherIssuer = "https://other-issuer.example/oidc";
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "staff-ref-1");
    fakes.staffDirectory.provision(otherIssuer, SUBJECT, "staff-ref-2");
    var service = fakes.linkService();

    UUID first = service.link(link(ISSUER, UUID.randomUUID())).accountRef();
    UUID second = service.link(link(otherIssuer, UUID.randomUUID())).accountRef();

    assertThat(second).isNotEqualTo(first);
    assertThat(fakes.personLinks.stored).containsOnlyKeys(first, second);
  }

  private void assertAlreadyLinked(LinkInstitutionalUserService service) {
    assertThatThrownBy(() -> service.link(link(ISSUER, UUID.randomUUID())))
        .isInstanceOf(IdentityAlreadyLinkedException.class);
  }

  private SetInstitutionalUserStatusCommand status(
      UUID target, AccountStatus requested, long version, UUID commandId) {
    return new SetInstitutionalUserStatusCommand(
        admin, target, requested, "POLICY_REVIEW", version, commandId);
  }

  private AssignInstitutionalRolesCommand roles(UUID target, long version, UUID commandId) {
    return new AssignInstitutionalRolesCommand(admin, target, List.of(), version, commandId);
  }

  private LinkInstitutionalUserCommand link(String issuer, UUID commandId) {
    return new LinkInstitutionalUserCommand(
        admin,
        issuer,
        SUBJECT,
        WORKS_AND_FINANCE_ADMINISTRATOR,
        InstitutionalScope.parse("GLOBAL"),
        0,
        commandId);
  }
}
