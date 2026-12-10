package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.AccountNotFoundException;
import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Activates, suspends and reactivates institutional accounts (RF-AUTH-14). A suspension also ends
 * the provider sessions, after the local change has committed.
 */
public final class SetInstitutionalUserStatusService {
  public static final String IDEMPOTENCY_OPERATION = "SetInstitutionalUserStatus";

  private final IdentityAccountRepository accounts;
  private final CommandReceiptRepository receipts;
  private final IdentityEventOutbox outbox;
  private final IdentitySecurityEventLog securityEvents;
  private final IdentityTransaction transactions;
  private final Clock clock;
  private final IdentityOperationTelemetry telemetry;
  private final IdentityProviderSessions sessions;

  public SetInstitutionalUserStatusService(
      IdentityAccountRepository accounts,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry,
      IdentityProviderSessions sessions) {
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.receipts = Objects.requireNonNull(receipts, "receipts");
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.securityEvents = Objects.requireNonNull(securityEvents, "securityEvents");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
    this.sessions = Objects.requireNonNull(sessions, "sessions");
  }

  public InstitutionalUserStatusResult setStatus(SetInstitutionalUserStatusCommand command) {
    Objects.requireNonNull(command, "command");
    return telemetry.observe(
        IdentityOperation.SET_INSTITUTIONAL_USER_STATUS,
        () -> {
          var change = transactions.required(() -> setStatusAtomically(command));
          // External call outside the transaction: the local denial never depends on the provider.
          change.sessionsToEnd().ifPresent(sessions::terminateSessions);
          return change.result();
        });
  }

  private record Change(
      InstitutionalUserStatusResult result, Optional<OidcIdentity> sessionsToEnd) {}

  private Change setStatusAtomically(SetInstitutionalUserStatusCommand command) {
    Instant now = clock.instant();
    // Authorization comes first: a replay by an actor who lost the role is denied too.
    SuperAdministratorGuard.require(accounts, command.actorAccountId(), now);

    var key =
        new CommandKey(
            command.actorAccountId().toString(), IDEMPOTENCY_OPERATION, command.commandId());
    var digest = requestDigest(command);
    if (receipts.claim(key, digest) instanceof CommandClaim.Completed) {
      // The digest binds target, status and expected version, so a replay reports the original
      // ones; the roles are those recorded now. A replayed suspension retries the termination
      // that may have failed.
      var current = target(command);
      return new Change(
          result(current, command.status(), command.expectedVersion() + 1),
          command.status() == AccountStatus.SUSPENDED
              ? Optional.of(current.oidcIdentity())
              : Optional.empty());
    }

    var account = target(command);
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
              "authorizationVersion", Long.toString(account.version())));
    }
    receipts.complete(key, digest, account.id());
    return new Change(
        result(account, command.status(), account.version()),
        account.status() == AccountStatus.SUSPENDED
            ? Optional.of(account.oidcIdentity())
            : Optional.empty());
  }

  private static InstitutionalUserStatusResult result(
      IdentityAccount account, AccountStatus status, long version) {
    var roles = account.assignments().stream().filter(item -> item.revokedAt() == null).toList();
    return new InstitutionalUserStatusResult(account.id(), status, roles, version);
  }

  private IdentityAccount target(SetInstitutionalUserStatusCommand command) {
    return accounts
        .findById(command.targetAccountId())
        .orElseThrow(() -> new AccountNotFoundException(command.targetAccountId()));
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
