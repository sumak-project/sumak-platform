package ec.gob.sumak.identity.application;

import static ec.gob.sumak.identity.application.InstitutionalFakes.NOW;
import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.AccountStatus.ACTIVE;
import static ec.gob.sumak.identity.domain.AccountStatus.PENDING;
import static ec.gob.sumak.identity.domain.AccountStatus.SUSPENDED;
import static ec.gob.sumak.identity.domain.InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.AccountNotFoundException;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.IdempotencyConflictException;
import ec.gob.sumak.identity.application.port.IdempotencyKey;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** SCRUM-68 / RF-AUTH-14,15 — in-memory fakes; atomicity is proven by IdentityRoleAssignmentIT. */
class AssignInstitutionalRolesServiceTest {
  private static final String NEWREF = UUID.randomUUID().toString();
  private static final String GEO_REF = UUID.randomUUID().toString();

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final AssignInstitutionalRolesService service = fakes.assignService();
  private final UUID admin = fakes.accounts.add(ACTIVE, 3, assignment(SUPER_ADMINISTRATOR));

  @Test
  void replacesRolesAndReturnsTheNewState() {
    var previous = assignment(INCIDENTS_AND_COMPLAINTS_OPERATOR);
    UUID target = fakes.accounts.add(ACTIVE, 2, previous);
    var from = NOW.minusSeconds(10);
    var until = NOW.plusSeconds(10);

    var result =
        service.assign(
            command(
                target,
                2,
                role(WORKS_AND_FINANCE_ADMINISTRATOR, "WORKS:w-1"),
                new RoleScope(
                    SUPER_ADMINISTRATOR, InstitutionalScope.parse("GLOBAL"), from, until)));

    assertThat(result.accountRef()).isEqualTo(target);
    assertThat(result.status()).isEqualTo(ACTIVE);
    assertThat(result.version()).isEqualTo(3);
    assertThat(result.roles())
        .extracting(
            RoleAssignment::role,
            RoleAssignment::scopeType,
            RoleAssignment::scopeRef,
            RoleAssignment::validFrom,
            RoleAssignment::validUntil,
            RoleAssignment::grantedByRef)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                WORKS_AND_FINANCE_ADMINISTRATOR, "WORKS", "w-1", NOW, null, admin.toString()),
            org.assertj.core.groups.Tuple.tuple(
                SUPER_ADMINISTRATOR, "GLOBAL", "GLOBAL", from, until, admin.toString()));
    var stored = fakes.accounts.get(target);
    assertThat(stored.version()).isEqualTo(3);
    assertThat(stored.activeAssignments(NOW)).containsExactlyElementsOf(result.roles());
    assertThat(stored.assignments().get(0).revokedAt()).isEqualTo(NOW);
    assertThat(fakes.accounts.expectedVersions).containsExactly(2L);
    assertThat(fakes.receipts.results.keySet())
        .extracting(IdempotencyKey::scopeKey, IdempotencyKey::operation)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(admin.toString(), "AssignInstitutionalRoles"));
  }

  @Test
  void recordsOneSecurityEventAndOneMinimalFact() {
    UUID target = fakes.accounts.add(ACTIVE, 4);

    service.assign(command(target, 4, role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:ec-17")));

    assertThat(fakes.securityEvents).hasSize(1);
    var security = fakes.securityEvents.get(0);
    assertThat(security)
        .isEqualTo(
            new InstitutionalFakes.SecurityEvent(
                security.eventId(), target, "ROLE_ASSIGNMENT_REPLACED", "SUCCESS", NOW, null));
    assertThat(fakes.events).hasSize(1);
    var event = fakes.events.get(0);
    assertThat(event.type()).isEqualTo("RoleAssignmentChanged");
    assertThat(event.schemaVersion()).isEqualTo(1);
    assertThat(event.aggregateRef()).isEqualTo(target);
    assertThat(event.aggregateVersion()).isEqualTo(5);
    assertThat(event.occurredAt()).isEqualTo(NOW);
    assertThat(event.payload())
        .isEqualTo(
            Map.of(
                "accountRef",
                target.toString(),
                "authorizationVersion",
                "5",
                "affectedScopeRef",
                "00000000-0000-0000-0000-000000000000"));
  }

  @Test
  void affectedScopeIsTheUuidReferenceOrTheGlobalSentinelWhenSeveralOrNotUuid() {
    var geo =
        new RoleAssignment(
            UUID.randomUUID(),
            WORKS_AND_FINANCE_ADMINISTRATOR,
            "GEO",
            GEO_REF,
            NOW.minusSeconds(60),
            null,
            null,
            "granter-ref");
    UUID revokedOnly = fakes.accounts.add(ACTIVE, 1, geo);
    service.assign(command(revokedOnly, 1));
    UUID moved = fakes.accounts.add(ACTIVE, 1, geo);
    service.assign(
        command(moved, 1, role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:" + UUID.randomUUID())));

    assertThat(fakes.events)
        .extracting(event -> event.payload().get("affectedScopeRef"))
        .containsExactly(GEO_REF, "00000000-0000-0000-0000-000000000000");
    assertThat(fakes.accounts.get(revokedOnly).activeAssignments(NOW)).isEmpty();
  }

  @Test
  void alreadyRevokedHistoryDoesNotWidenTheAffectedScope() {
    var old =
        new RoleAssignment(
            UUID.randomUUID(),
            WORKS_AND_FINANCE_ADMINISTRATOR,
            "GEO",
            "old",
            NOW.minusSeconds(60),
            null,
            NOW.minusSeconds(30),
            "granter-ref");
    UUID target = fakes.accounts.add(ACTIVE, 1, old);

    service.assign(command(target, 1, role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:" + NEWREF)));

    assertThat(fakes.events.get(0).payload()).containsEntry("affectedScopeRef", NEWREF);
  }

  @Test
  void superAdministratorMayAdministerItsOwnAccount() {
    var result = service.assign(command(admin, 3));

    assertThat(result.roles()).isEmpty();
    assertThat(fakes.accounts.get(admin).activeAssignments(NOW)).isEmpty();
  }

  @Test
  void invalidRolesAndPeriodsAreRejectedWithoutWrites() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var works = role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a");
    var ended =
        new RoleScope(
            SUPER_ADMINISTRATOR, InstitutionalScope.parse("GLOBAL"), NOW.minusSeconds(60), NOW);
    var endedFromNow =
        new RoleScope(
            SUPER_ADMINISTRATOR, InstitutionalScope.parse("GLOBAL"), null, NOW.minusSeconds(1));

    for (var variant :
        List.of(
            command(target, 1, role(InstitutionalRole.CITIZEN, "GLOBAL")),
            command(target, 1, works, works),
            command(target, 1, ended),
            command(target, 1, endedFromNow))) {
      assertThatThrownBy(() -> service.assign(variant))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertNothingWritten();
  }

  @Test
  void nonActiveOrCitizenTargetsAreRejectedWithoutWrites() {
    UUID citizen = UUID.randomUUID();
    fakes.accounts.put(citizen, IdentityChannel.CITIZEN, ACTIVE, 1, List.of());

    for (UUID target :
        List.of(fakes.accounts.add(PENDING, 1), fakes.accounts.add(SUSPENDED, 1), citizen)) {
      assertThatThrownBy(() -> service.assign(command(target, 1)))
          .isInstanceOf(IllegalStateException.class);
    }
    assertNothingWritten();
  }

  @Test
  void staleExpectedVersionConflictsWithoutWrites() {
    UUID target = fakes.accounts.add(ACTIVE, 7);

    for (long stale : new long[] {6, 8}) {
      assertThatThrownBy(() -> service.assign(command(target, stale)))
          .isInstanceOf(OptimisticConcurrencyException.class);
    }
    assertNothingWritten();
  }

  @Test
  void unknownTargetIsReportedWithoutWrites() {
    assertThatThrownBy(() -> service.assign(command(UUID.randomUUID(), 0)))
        .isInstanceOf(AccountNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void replayReturnsTheSameResultWithoutASecondEffect() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var command =
        command(
            target,
            1,
            role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a"),
            role(INCIDENTS_AND_COMPLAINTS_OPERATOR, "GEO:b"));
    var first = service.assign(command);

    assertThat(service.assign(command)).isEqualTo(first);

    assertThat(fakes.accounts.expectedVersions).containsExactly(1L);
    assertThat(fakes.securityEvents).hasSize(1);
    assertThat(fakes.events).hasSize(1);
    assertThat(fakes.receipts.results).hasSize(1);
  }

  @Test
  void replayAfterALaterReplacementStillReturnsTheOriginalResult() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var command = command(target, 1, role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a"));
    var first = service.assign(command);
    service.assign(command(target, 2));

    assertThat(service.assign(command)).isEqualTo(first);
    assertThat(fakes.accounts.expectedVersions).containsExactly(1L, 2L);
  }

  @Test
  void sameCommandIdWithADifferentPayloadConflicts() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    UUID other = fakes.accounts.add(ACTIVE, 1);
    UUID commandId = UUID.randomUUID();
    var a = role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a");
    var b = role(INCIDENTS_AND_COMPLAINTS_OPERATOR, "GEO:b");
    service.assign(new AssignInstitutionalRolesCommand(admin, target, List.of(a, b), 1, commandId));
    var reversed = new ArrayList<>(List.of(a, b));
    Collections.reverse(reversed);
    var timed = new RoleScope(a.role(), a.scope(), NOW.minusSeconds(1), NOW.plusSeconds(1));

    for (var variant :
        List.of(
            new AssignInstitutionalRolesCommand(admin, other, List.of(a, b), 1, commandId),
            new AssignInstitutionalRolesCommand(admin, target, List.of(a, b), 2, commandId),
            new AssignInstitutionalRolesCommand(admin, target, List.of(a), 1, commandId),
            new AssignInstitutionalRolesCommand(admin, target, reversed, 1, commandId),
            new AssignInstitutionalRolesCommand(admin, target, List.of(timed, b), 1, commandId))) {
      assertThatThrownBy(() -> service.assign(variant))
          .isInstanceOf(IdempotencyConflictException.class);
    }
    assertThat(fakes.accounts.expectedVersions).hasSize(1);
    assertThat(fakes.events).hasSize(1);
    assertThat(fakes.securityEvents).hasSize(1);
  }

  @Test
  void commandValidatesSizeVersionAndNullsAndCopiesTheList() {
    UUID id = UUID.randomUUID();
    var item = role(SUPER_ADMINISTRATOR, "GLOBAL");

    assertThat(
            new AssignInstitutionalRolesCommand(id, id, Collections.nCopies(50, item), 0, id)
                .assignments())
        .hasSize(50);
    assertThatThrownBy(
            () -> new AssignInstitutionalRolesCommand(id, id, Collections.nCopies(51, item), 0, id))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new AssignInstitutionalRolesCommand(id, id, List.of(), -1, id))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new AssignInstitutionalRolesCommand(null, id, List.of(), 0, id))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new AssignInstitutionalRolesCommand(id, null, List.of(), 0, id))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new AssignInstitutionalRolesCommand(id, id, null, 0, id))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new AssignInstitutionalRolesCommand(id, id, List.of(), 0, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new RoleScope(null, item.scope(), null, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new RoleScope(SUPER_ADMINISTRATOR, null, null, null))
        .isInstanceOf(NullPointerException.class);

    var mutable = new ArrayList<>(List.of(item));
    var command = new AssignInstitutionalRolesCommand(id, id, mutable, 0, id);
    mutable.clear();
    assertThat(command.assignments()).containsExactly(item);
  }

  @Test
  void everyRoleChangeEndsTheTargetSessionsAfterTheTransaction() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var identity = fakes.accounts.get(target).oidcIdentity();

    service.assign(command(target, 1, role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a")));
    service.assign(command(target, 2));

    assertThat(fakes.sessions.terminated).containsExactly(identity, identity);
    assertThat(fakes.sessions.callsInsideTransaction).isZero();
  }

  @Test
  void deniedActorNeverReachesTheProvider() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var denied =
        new AssignInstitutionalRolesCommand(
            UUID.randomUUID(), target, List.of(), 1, UUID.randomUUID());

    assertThatThrownBy(() -> service.assign(denied))
        .isInstanceOf(AuthorizationDeniedException.class);
    assertNothingWritten();
  }

  @Test
  void providerFailureKeepsTheRolesAndAReplayRetriesOnlyTheTermination() {
    UUID target = fakes.accounts.add(ACTIVE, 1);
    var command = command(target, 1, role(WORKS_AND_FINANCE_ADMINISTRATOR, "GEO:a"));
    fakes.sessions.failing = true;

    for (int attempt = 0; attempt < 2; attempt++) {
      assertThatThrownBy(() -> service.assign(command))
          .isInstanceOf(ProviderSessionTerminationException.class);
    }
    fakes.sessions.failing = false;
    var result = service.assign(command);

    assertThat(result.version()).isEqualTo(2);
    assertThat(fakes.accounts.get(target).version()).isEqualTo(2);
    assertThat(fakes.accounts.get(target).activeAssignments(NOW))
        .containsExactlyElementsOf(result.roles());
    var identity = fakes.accounts.get(target).oidcIdentity();
    assertThat(fakes.sessions.terminated).containsExactly(identity, identity, identity);
    assertThat(fakes.sessions.callsInsideTransaction).isZero();
    assertThat(fakes.accounts.expectedVersions).containsExactly(1L);
    assertThat(fakes.securityEvents).hasSize(1);
    assertThat(fakes.events).hasSize(1);
    assertThat(fakes.receipts.results).hasSize(1);
  }

  private void assertNothingWritten() {
    assertThat(fakes.accounts.expectedVersions).isEmpty();
    assertThat(fakes.securityEvents).isEmpty();
    assertThat(fakes.events).isEmpty();
    assertThat(fakes.receipts.results).isEmpty();
    assertThat(fakes.sessions.terminated).isEmpty();
  }

  private AssignInstitutionalRolesCommand command(UUID target, long version, RoleScope... roles) {
    return new AssignInstitutionalRolesCommand(
        admin, target, List.of(roles), version, UUID.randomUUID());
  }

  private static RoleScope role(InstitutionalRole role, String scope) {
    return new RoleScope(role, InstitutionalScope.parse(scope), null, null);
  }
}
