package ec.gob.sumak.identity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.CommandReceipt;
import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdempotencyKey;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * SCRUM-60 — Optimistic concurrency: no blind retry (unit, in-memory fakes, no DB).
 *
 * <p>Acceptance: stale concurrent writers conflict; two simultaneous edits produce one success /
 * one conflict; <strong>no blind retry</strong>. A conflicting write must surface {@link
 * OptimisticConcurrencyException} to the caller; the port is invoked exactly once; no automatic
 * re-read + re-apply + retry; no retry with a different version; no fallback; no partial downstream
 * effects.
 *
 * <p>Docs: "Retry sólo comando seguro" (docs/04_Arquitectura/01_Vistas_y_patrones.md — Lock
 * optimista) and "no reintentar I/O bajo transacción". A caller that wants to retry must re-read
 * state and re-issue a NEW command explicitly (and, for LinkInstitutionalUser, replay is then
 * served by the idempotency record).
 */
class OptimisticConcurrencyNoBlindRetryTest {

  private static final Instant FIXED_NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
  private static final String ISSUER = "https://issuer.example/oidc";
  private static final String SUBJECT = "staff-123";

  @Test
  void concurrentModificationSurfacesConflictAndSaveIsAttemptedExactlyOnce() {
    var accounts = new CountingConflictRepository();
    var receipts = new NoopReceiptRepository();
    var outbox = new RecordingOutbox();
    var service = service(accounts, receipts, outbox);

    assertThatThrownBy(() -> service.link(command()))
        .isInstanceOf(OptimisticConcurrencyException.class);

    // no blind retry: exactly one save attempt
    assertThat(accounts.saveAttempts).isEqualTo(1);
    // no re-read + re-apply loop before giving up: identity checked once, no re-read after conflict
    assertThat(accounts.existsByOidcIdentityCalls).isEqualTo(1);
    // the only read by id is the actor authorization check
    assertThat(accounts.findByIdCalls).isEqualTo(1);
    // no partial effects leak outside the (rolled-back) transaction
    assertThat(outbox.appended).isEmpty();
    assertThat(receipts.recorded).isEmpty();
  }

  @Test
  void conflictIsNotSwallowedAsIdempotentSuccessOrAlreadyLinked() {
    var accounts = new CountingConflictRepository();
    var service = service(accounts, new NoopReceiptRepository(), new RecordingOutbox());

    // conflict must NOT be translated into a silent replay/success...
    assertThatThrownBy(() -> service.link(command()))
        .isInstanceOf(OptimisticConcurrencyException.class)
        // ...nor masked as the domain "already linked" error
        .hasMessageNotContaining("already linked");
    assertThat(accounts.saveAttempts).isEqualTo(1);
  }

  // ---- fakes ----

  private static final UUID ACTOR = UUID.randomUUID();

  private static LinkInstitutionalUserCommand command() {
    return new LinkInstitutionalUserCommand(
        ACTOR,
        ISSUER,
        SUBJECT,
        InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR,
        InstitutionalScope.parse("GLOBAL"),
        0,
        UUID.randomUUID());
  }

  private static LinkInstitutionalUserService service(
      IdentityAccountRepository accounts,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox) {
    var fakes = new InstitutionalFakes();
    fakes.staffDirectory.provision(ISSUER, SUBJECT, "synthetic-staff-ref");
    return new LinkInstitutionalUserService(
        accounts,
        fakes.personLinks,
        fakes.staffDirectory,
        receipts,
        outbox,
        (eventId, accountId, kind, outcome, occurredAt, reasonCode) -> {
          throw new AssertionError("no security event after a failed save");
        },
        new IdentityTransaction() {
          @Override
          public <T> T required(Supplier<T> work) {
            return work.get();
          }
        },
        FIXED_CLOCK,
        InstitutionalFakes.passThroughTelemetry());
  }

  private static final class CountingConflictRepository implements IdentityAccountRepository {
    int saveAttempts;
    int findByIdCalls;
    int existsByOidcIdentityCalls;

    @Override
    public Optional<IdentityAccount> findById(UUID accountId) {
      findByIdCalls++;
      return Optional.of(
          IdentityAccount.restore(
              ACTOR,
              new OidcIdentity(ISSUER, "synthetic-admin"),
              IdentityChannel.STAFF,
              AccountStatus.ACTIVE,
              0,
              List.of(InstitutionalFakes.assignment(InstitutionalRole.SUPER_ADMINISTRATOR))));
    }

    @Override
    public Optional<IdentityAccount> findByOidcIdentity(OidcIdentity identity) {
      return Optional.empty();
    }

    @Override
    public boolean existsByOidcIdentity(OidcIdentity identity) {
      existsByOidcIdentityCalls++;
      return false;
    }

    @Override
    public void save(IdentityAccount account, long expectedVersion) {
      saveAttempts++;
      throw new OptimisticConcurrencyException(
          "conditional update affected 0 rows; expected row_version=" + expectedVersion);
    }
  }

  private static final class NoopReceiptRepository implements CommandReceiptRepository {
    final List<CommandReceipt> recorded = new ArrayList<>();

    @Override
    public CommandClaim claim(CommandKey key, String digest) {
      return new CommandClaim.Acquired();
    }

    @Override
    public void complete(CommandKey key, String digest, UUID resourceRef) {
      var id = new IdempotencyKey(key.scopeKey(), key.operation(), key.commandId());
      recorded.add(new CommandReceipt(id, digest, resourceRef));
    }
  }

  private static final class RecordingOutbox implements IdentityEventOutbox {
    final List<Map<String, ?>> appended = new ArrayList<>();

    @Override
    public void append(
        UUID eventId,
        String eventType,
        int schemaVersion,
        UUID aggregateRef,
        long aggregateVersion,
        Instant occurredAt,
        Map<String, ?> payload) {
      appended.add(Map.copyOf(payload));
    }
  }
}
