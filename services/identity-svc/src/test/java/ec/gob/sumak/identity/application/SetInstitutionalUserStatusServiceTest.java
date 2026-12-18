package ec.gob.sumak.identity.application;

import static ec.gob.sumak.identity.domain.AccountStatus.ACTIVE;
import static ec.gob.sumak.identity.domain.AccountStatus.PENDING;
import static ec.gob.sumak.identity.domain.AccountStatus.SUSPENDED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.AccountNotFoundException;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.CommandReceipt;
import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdempotencyConflictException;
import ec.gob.sumak.identity.application.port.IdempotencyKey;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.application.port.ProviderSessionTerminationException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** SCRUM-61 / RF-AUTH-14 — in-memory fakes; atomicity is proven by IdentityAccountStatusIT. */
class SetInstitutionalUserStatusServiceTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

  private final Accounts accounts = new Accounts();
  private final Receipts receipts = new Receipts();
  private final List<Event> events = new ArrayList<>();
  private final List<SecurityEvent> securityEvents = new ArrayList<>();
  private boolean inTransaction;
  private final InstitutionalFakes.Sessions sessions =
      new InstitutionalFakes.Sessions(() -> inTransaction);
  private final SetInstitutionalUserStatusService service = service();
  private final UUID admin = accounts.add(ACTIVE, 3, superAdmin(null, null));

  @Test
  void superAdministratorActivatesSuspendsAndReactivates() {
    UUID target = accounts.add(PENDING, 0);

    assertThat(service.setStatus(command(admin, target, ACTIVE, 0)))
        .isEqualTo(new InstitutionalUserStatusResult(target, ACTIVE, List.of(), 1));
    assertThat(service.setStatus(command(admin, target, SUSPENDED, 1)))
        .isEqualTo(new InstitutionalUserStatusResult(target, SUSPENDED, List.of(), 2));
    assertThat(service.setStatus(command(admin, target, ACTIVE, 2)))
        .isEqualTo(new InstitutionalUserStatusResult(target, ACTIVE, List.of(), 3));

    assertThat(accounts.get(target).status()).isEqualTo(ACTIVE);
    assertThat(accounts.get(target).version()).isEqualTo(3);
    assertThat(accounts.expectedVersions).containsExactly(0L, 1L, 2L);
    assertThat(securityEvents)
        .extracting(SecurityEvent::kind)
        .containsExactly("ACCOUNT_ACTIVATED", "ACCOUNT_SUSPENDED", "ACCOUNT_REACTIVATED");
    assertThat(events).extracting(Event::type).containsExactly("AccountSuspended");
    assertThat(receipts.results).hasSize(3);
  }

  @Test
  void suspensionPublishesMinimalFactWithNumericAuthorizationVersion() {
    UUID target = accounts.add(ACTIVE, 4);

    service.setStatus(command(admin, target, SUSPENDED, 4));

    assertThat(events).hasSize(1);
    var event = events.get(0);
    assertThat(event.eventId()).isNotNull();
    assertThat(event.type()).isEqualTo("AccountSuspended");
    assertThat(event.schemaVersion()).isEqualTo(1);
    assertThat(event.aggregateRef()).isEqualTo(target);
    assertThat(event.aggregateVersion()).isEqualTo(5);
    assertThat(event.occurredAt()).isEqualTo(NOW);
    assertThat(event.payload())
        .isEqualTo(
            Map.of(
                "accountRef",
                target.toString(),
                "status",
                "SUSPENDED",
                "authorizationVersion",
                "5"));
  }

  @Test
  void activationAndReactivationPublishNoFact() {
    service.setStatus(command(admin, accounts.add(PENDING, 0), ACTIVE, 0));
    service.setStatus(command(admin, accounts.add(SUSPENDED, 2), ACTIVE, 2));

    assertThat(events).isEmpty();
    assertThat(securityEvents).hasSize(2);
  }

  @Test
  void securityEventRecordsTargetKindOutcomeTimeAndReasonCode() {
    UUID target = accounts.add(ACTIVE, 1);

    service.setStatus(command(admin, target, SUSPENDED, 1));

    assertThat(securityEvents).hasSize(1);
    var event = securityEvents.get(0);
    assertThat(event.eventId()).isNotNull();
    assertThat(event)
        .isEqualTo(
            new SecurityEvent(
                event.eventId(), target, "ACCOUNT_SUSPENDED", "SUCCESS", NOW, "POLICY_REVIEW"));
  }

  @Test
  void actorWithoutSuperAdministratorRoleIsDenied() {
    var otherRole = assignment(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, null, null);
    assertDenied(accounts.add(ACTIVE, 0, otherRole));
    assertDenied(accounts.add(ACTIVE, 0));
  }

  @Test
  void suspendedOrPendingAdministratorIsDenied() {
    assertDenied(accounts.add(SUSPENDED, 0, superAdmin(null, null)));
    assertDenied(accounts.add(PENDING, 0, superAdmin(null, null)));
  }

  @Test
  void expiredOrRevokedAdministratorRoleIsDenied() {
    assertDenied(accounts.add(ACTIVE, 0, superAdmin(NOW, null)));
    assertDenied(accounts.add(ACTIVE, 0, superAdmin(null, NOW.minusSeconds(1))));
  }

  @Test
  void unknownActorIsDenied() {
    assertDenied(UUID.randomUUID());
  }

  @Test
  void deniedActorLearnsNothingAboutAnUnknownTarget() {
    assertThatThrownBy(
            () -> service.setStatus(command(UUID.randomUUID(), UUID.randomUUID(), SUSPENDED, 0)))
        .isInstanceOf(AuthorizationDeniedException.class);
    assertNothingWritten();
  }

  @Test
  void repeatedAndInvalidTransitionsAreRejectedWithoutWrites() {
    assertInvalid(PENDING, SUSPENDED);
    assertInvalid(ACTIVE, ACTIVE);
    assertInvalid(SUSPENDED, SUSPENDED);
  }

  @Test
  void repeatingAnAppliedChangeWithANewCommandIsRejected() {
    UUID target = accounts.add(ACTIVE, 1);
    service.setStatus(command(admin, target, SUSPENDED, 1));

    assertThatThrownBy(() -> service.setStatus(command(admin, target, SUSPENDED, 2)))
        .isInstanceOf(IllegalStateException.class);

    assertThat(accounts.expectedVersions).hasSize(1);
    assertThat(securityEvents).hasSize(1);
    assertThat(events).hasSize(1);
    assertThat(receipts.results).hasSize(1);
  }

  @Test
  void staleExpectedVersionConflictsWithoutWrites() {
    UUID target = accounts.add(ACTIVE, 7);

    for (long stale : new long[] {6, 8}) {
      assertThatThrownBy(() -> service.setStatus(command(admin, target, SUSPENDED, stale)))
          .isInstanceOf(OptimisticConcurrencyException.class);
    }

    assertThat(accounts.get(target).status()).isEqualTo(ACTIVE);
    assertNothingWritten();
  }

  @Test
  void unknownTargetIsReportedWithoutWrites() {
    assertThatThrownBy(() -> service.setStatus(command(admin, UUID.randomUUID(), SUSPENDED, 0)))
        .isInstanceOf(AccountNotFoundException.class);
    assertNothingWritten();
  }

  @Test
  void replayReturnsSameResultWithoutSecondWriteEvenAfterLaterChanges() {
    UUID target = accounts.add(ACTIVE, 1);
    var suspend = command(admin, target, SUSPENDED, 1);
    var first = service.setStatus(suspend);

    assertThat(service.setStatus(suspend)).isEqualTo(first);
    service.setStatus(command(admin, target, ACTIVE, 2));
    assertThat(service.setStatus(suspend)).isEqualTo(first);

    assertThat(accounts.get(target).status()).isEqualTo(ACTIVE);
    assertThat(accounts.expectedVersions).containsExactly(1L, 2L);
    assertThat(securityEvents).hasSize(2);
    assertThat(events).hasSize(1);
    assertThat(receipts.results).hasSize(2);
  }

  @Test
  void replayByAnActorWhoLostTheRoleIsDenied() {
    UUID target = accounts.add(ACTIVE, 1);
    var suspend = command(admin, target, SUSPENDED, 1);
    service.setStatus(suspend);
    accounts.put(admin, SUSPENDED, 4, List.of(superAdmin(null, null)));

    assertThatThrownBy(() -> service.setStatus(suspend))
        .isInstanceOf(AuthorizationDeniedException.class);
    assertThat(accounts.expectedVersions).hasSize(1);
    assertThat(sessions.terminated).hasSize(1);
  }

  @Test
  void sameCommandIdWithDifferentPayloadConflicts() {
    UUID target = accounts.add(ACTIVE, 1);
    UUID other = accounts.add(ACTIVE, 1);
    UUID commandId = UUID.randomUUID();
    service.setStatus(
        new SetInstitutionalUserStatusCommand(
            admin, target, SUSPENDED, "POLICY_REVIEW", 1, commandId));

    var variants =
        List.of(
            new SetInstitutionalUserStatusCommand(
                admin, other, SUSPENDED, "POLICY_REVIEW", 1, commandId),
            new SetInstitutionalUserStatusCommand(
                admin, target, ACTIVE, "POLICY_REVIEW", 1, commandId),
            new SetInstitutionalUserStatusCommand(
                admin, target, SUSPENDED, "OTHER_REASON", 1, commandId),
            new SetInstitutionalUserStatusCommand(
                admin, target, SUSPENDED, "POLICY_REVIEW", 2, commandId));
    for (var variant : variants) {
      assertThatThrownBy(() -> service.setStatus(variant))
          .isInstanceOf(IdempotencyConflictException.class);
    }

    assertThat(accounts.expectedVersions).hasSize(1);
    assertThat(securityEvents).hasSize(1);
    assertThat(events).hasSize(1);
    assertThat(receipts.results).hasSize(1);
  }

  @Test
  void idempotencyKeyIsScopedPerActor() {
    UUID secondAdmin = accounts.add(ACTIVE, 0, superAdmin(null, null));
    UUID target = accounts.add(ACTIVE, 1);
    UUID other = accounts.add(ACTIVE, 1);
    UUID commandId = UUID.randomUUID();

    service.setStatus(
        new SetInstitutionalUserStatusCommand(
            admin, target, SUSPENDED, "POLICY_REVIEW", 1, commandId));
    service.setStatus(
        new SetInstitutionalUserStatusCommand(
            secondAdmin, other, SUSPENDED, "POLICY_REVIEW", 1, commandId));

    assertThat(accounts.get(other).status()).isEqualTo(SUSPENDED);
    assertThat(receipts.results.keySet())
        .containsExactlyInAnyOrder(
            new IdempotencyKey(admin.toString(), "SetInstitutionalUserStatus", commandId),
            new IdempotencyKey(secondAdmin.toString(), "SetInstitutionalUserStatus", commandId));
  }

  @Test
  void suspensionEndsTheTargetSessionsOnlyAfterTheTransaction() {
    UUID target = accounts.add(ACTIVE, 1);

    service.setStatus(command(admin, target, SUSPENDED, 1));

    assertThat(sessions.terminated).containsExactly(accounts.get(target).oidcIdentity());
    assertThat(sessions.callsInsideTransaction).isZero();
  }

  @Test
  void activationAndReactivationKeepSessionsEvenWhenReplayed() {
    for (var command :
        List.of(
            command(admin, accounts.add(PENDING, 0), ACTIVE, 0),
            command(admin, accounts.add(SUSPENDED, 2), ACTIVE, 2))) {
      service.setStatus(command);
      service.setStatus(command);
    }

    assertThat(sessions.terminated).isEmpty();
  }

  @Test
  void providerFailureKeepsTheSuspensionAndAReplayRetriesOnlyTheTermination() {
    UUID target = accounts.add(ACTIVE, 1);
    var suspend = command(admin, target, SUSPENDED, 1);
    sessions.failing = true;

    for (int attempt = 0; attempt < 2; attempt++) {
      assertThatThrownBy(() -> service.setStatus(suspend))
          .isInstanceOf(ProviderSessionTerminationException.class);
    }
    sessions.failing = false;
    var result = service.setStatus(suspend);

    assertThat(result)
        .isEqualTo(new InstitutionalUserStatusResult(target, SUSPENDED, List.of(), 2));
    assertThat(accounts.get(target).status()).isEqualTo(SUSPENDED);
    assertThat(accounts.get(target).version()).isEqualTo(2);
    var identity = accounts.get(target).oidcIdentity();
    assertThat(sessions.terminated).containsExactly(identity, identity, identity);
    assertThat(sessions.callsInsideTransaction).isZero();
    assertThat(accounts.expectedVersions).containsExactly(1L);
    assertThat(securityEvents).hasSize(1);
    assertThat(events).hasSize(1);
    assertThat(receipts.results).hasSize(1);
  }

  private void assertDenied(UUID actor) {
    UUID target = accounts.add(ACTIVE, 1);
    assertThatThrownBy(() -> service.setStatus(command(actor, target, SUSPENDED, 1)))
        .isInstanceOf(AuthorizationDeniedException.class);
    assertThat(accounts.get(target).status()).isEqualTo(ACTIVE);
    assertThat(receipts.queries).isZero();
    assertNothingWritten();
  }

  private void assertInvalid(AccountStatus current, AccountStatus requested) {
    UUID target = accounts.add(current, 1);
    assertThatThrownBy(() -> service.setStatus(command(admin, target, requested, 1)))
        .as(current + " -> " + requested)
        .isInstanceOf(IllegalStateException.class);
    assertThat(accounts.get(target).status()).isEqualTo(current);
    assertNothingWritten();
  }

  private void assertNothingWritten() {
    assertThat(accounts.expectedVersions).isEmpty();
    assertThat(securityEvents).isEmpty();
    assertThat(events).isEmpty();
    assertThat(receipts.results).isEmpty();
    assertThat(sessions.terminated).isEmpty();
  }

  private SetInstitutionalUserStatusService service() {
    IdentityEventOutbox outbox =
        (eventId, type, schemaVersion, aggregateRef, aggregateVersion, occurredAt, payload) ->
            events.add(
                new Event(
                    eventId,
                    type,
                    schemaVersion,
                    aggregateRef,
                    aggregateVersion,
                    occurredAt,
                    Map.copyOf(payload)));
    IdentitySecurityEventLog log =
        (eventId, accountId, kind, outcome, occurredAt, reasonCode) ->
            securityEvents.add(
                new SecurityEvent(eventId, accountId, kind, outcome, occurredAt, reasonCode));
    var transaction =
        new IdentityTransaction() {
          @Override
          public <T> T required(Supplier<T> work) {
            inTransaction = true;
            try {
              return work.get();
            } finally {
              inTransaction = false;
            }
          }
        };
    return new SetInstitutionalUserStatusService(
        accounts,
        receipts,
        outbox,
        log,
        transaction,
        Clock.fixed(NOW, ZoneOffset.UTC),
        InstitutionalFakes.passThroughTelemetry(),
        sessions);
  }

  private static SetInstitutionalUserStatusCommand command(
      UUID actor, UUID target, AccountStatus status, long version) {
    return new SetInstitutionalUserStatusCommand(
        actor, target, status, "POLICY_REVIEW", version, UUID.randomUUID());
  }

  private static RoleAssignment superAdmin(Instant validUntil, Instant revokedAt) {
    return assignment(InstitutionalRole.SUPER_ADMINISTRATOR, validUntil, revokedAt);
  }

  private static RoleAssignment assignment(
      InstitutionalRole role, Instant validUntil, Instant revokedAt) {
    return new RoleAssignment(
        UUID.randomUUID(),
        role,
        "municipality",
        "mun-001",
        NOW.minusSeconds(3600),
        validUntil,
        revokedAt,
        "granter-ref");
  }

  private record Event(
      UUID eventId,
      String type,
      int schemaVersion,
      UUID aggregateRef,
      long aggregateVersion,
      Instant occurredAt,
      Map<String, Object> payload) {}

  private record SecurityEvent(
      UUID eventId,
      UUID accountId,
      String kind,
      String outcome,
      Instant occurredAt,
      String reasonCode) {}

  /** Returns fresh copies so that unsaved mutations never leak into stored state. */
  private static final class Accounts implements IdentityAccountRepository {
    private final Map<UUID, IdentityAccount> stored = new HashMap<>();
    final List<Long> expectedVersions = new ArrayList<>();

    UUID add(AccountStatus status, long version, RoleAssignment... assignments) {
      UUID id = UUID.randomUUID();
      put(id, status, version, List.of(assignments));
      return id;
    }

    void put(UUID id, AccountStatus status, long version, List<RoleAssignment> assignments) {
      stored.put(
          id,
          IdentityAccount.restore(
              id,
              new OidcIdentity("https://issuer.example/oidc", "synthetic-" + id),
              IdentityChannel.STAFF,
              status,
              version,
              assignments));
    }

    IdentityAccount get(UUID id) {
      return stored.get(id);
    }

    @Override
    public Optional<IdentityAccount> findById(UUID id) {
      return Optional.ofNullable(stored.get(id))
          .map(
              a ->
                  IdentityAccount.restore(
                      a.id(),
                      a.oidcIdentity(),
                      a.channel(),
                      a.status(),
                      a.version(),
                      a.assignments()));
    }

    @Override
    public Optional<IdentityAccount> findByOidcIdentity(OidcIdentity identity) {
      return Optional.empty();
    }

    @Override
    public boolean existsByOidcIdentity(OidcIdentity identity) {
      return false;
    }

    @Override
    public void save(IdentityAccount account, long expectedVersion) {
      expectedVersions.add(expectedVersion);
      stored.put(account.id(), account);
    }
  }

  private static final class Receipts implements CommandReceiptRepository {
    final Map<IdempotencyKey, CommandReceipt> results = new HashMap<>();
    int queries;

    @Override
    public CommandClaim claim(CommandKey key, String digest) {
      queries++;
      var receipt =
          results.get(new IdempotencyKey(key.scopeKey(), key.operation(), key.commandId()));
      if (receipt == null) {
        return new CommandClaim.Acquired();
      }
      if (!receipt.requestDigestSha256().equals(digest)) {
        throw new IdempotencyConflictException(
            "command key was already used with a different request digest");
      }
      return new CommandClaim.Completed(receipt.resourceRef());
    }

    @Override
    public void complete(CommandKey key, String digest, UUID resourceRef) {
      var id = new IdempotencyKey(key.scopeKey(), key.operation(), key.commandId());
      results.put(id, new CommandReceipt(id, digest, resourceRef));
    }
  }
}
