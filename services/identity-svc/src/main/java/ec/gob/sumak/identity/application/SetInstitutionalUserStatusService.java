package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.AccountNotFoundException;
import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Activates, suspends and reactivates institutional accounts (RF-AUTH-14). */
public final class SetInstitutionalUserStatusService {
  public static final String IDEMPOTENCY_OPERATION = "SetInstitutionalUserStatus";

  private final IdentityAccountRepository accounts;
  private final CommandReceiptRepository receipts;
  private final IdentityEventOutbox outbox;
  private final IdentitySecurityEventLog securityEvents;
  private final IdentityTransaction transactions;
  private final Clock clock;

  public SetInstitutionalUserStatusService(
      IdentityAccountRepository accounts,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock) {
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.receipts = Objects.requireNonNull(receipts, "receipts");
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.securityEvents = Objects.requireNonNull(securityEvents, "securityEvents");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public InstitutionalUserStatusResult setStatus(SetInstitutionalUserStatusCommand command) {
    Objects.requireNonNull(command, "command");
    return transactions.required(() -> setStatusAtomically(command));
  }

  private InstitutionalUserStatusResult setStatusAtomically(
      SetInstitutionalUserStatusCommand command) {
    Instant now = clock.instant();
    // Authorization comes first: a replay by an actor who lost the role is denied too.
    requireSuperAdministrator(command.actorAccountId(), now);

    var key =
        new CommandKey(
            command.actorAccountId().toString(), IDEMPOTENCY_OPERATION, command.commandId());
    var digest = requestDigest(command);
    // The digest binds target, status and expected version, so a replay has the original result.
    var result =
        new InstitutionalUserStatusResult(
            command.targetAccountId(), command.status(), command.expectedVersion() + 1);
    if (receipts.claim(key, digest) instanceof CommandClaim.Completed) {
      return result;
    }

    var account =
        accounts
            .findById(command.targetAccountId())
            .orElseThrow(() -> new AccountNotFoundException(command.targetAccountId()));
    if (account.version() != command.expectedVersion()) {
      throw new OptimisticConcurrencyException(account.id(), command.expectedVersion());
    }

    String kind = apply(account, command.status());
    accounts.save(account, command.expectedVersion());
    securityEvents.append(
        UUID.randomUUID(), account.id(), kind, "SUCCESS", now, command.reasonCode());
    if (account.status() == AccountStatus.SUSPENDED) {
      outbox.append(
          UUID.randomUUID(),
          "AccountSuspended",
          1,
          account.id(),
          account.version(),
          now,
          Map.of(
              "accountRef", account.id().toString(),
              "status", account.status().name(),
              "authorizationVersion", account.version()));
    }
    receipts.complete(key, digest, account.id());
    return result;
  }

  private void requireSuperAdministrator(UUID actorAccountId, Instant now) {
    boolean allowed =
        accounts
            .findById(actorAccountId)
            .map(actor -> actor.holdsActiveRole(InstitutionalRole.SUPER_ADMINISTRATOR, now))
            .orElse(false);
    if (!allowed) {
      throw new AuthorizationDeniedException("actor may not change institutional account status");
    }
  }

  private static String apply(IdentityAccount account, AccountStatus requested) {
    if (requested == AccountStatus.SUSPENDED) {
      account.suspend();
      return "ACCOUNT_SUSPENDED";
    }
    if (account.status() == AccountStatus.PENDING) {
      account.activate();
      return "ACCOUNT_ACTIVATED";
    }
    account.reactivate();
    return "ACCOUNT_REACTIVATED";
  }

  private static String requestDigest(SetInstitutionalUserStatusCommand command) {
    String canonical =
        String.join(
            "\n",
            command.targetAccountId().toString(),
            command.status().name(),
            command.reasonCode(),
            Long.toString(command.expectedVersion()));
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }
}
