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
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Replaces the institutional roles of a staff account (RF-AUTH-14, RF-AUTH-15). Every role change
 * also ends the provider sessions, after the local change has committed.
 */
public final class AssignInstitutionalRolesService {
  public static final String IDEMPOTENCY_OPERATION = "AssignInstitutionalRoles";

  private final IdentityAccountRepository accounts;
  private final CommandReceiptRepository receipts;
  private final IdentityEventOutbox outbox;
  private final IdentitySecurityEventLog securityEvents;
  private final IdentityTransaction transactions;
  private final Clock clock;
  private final IdentityOperationTelemetry telemetry;
  private final IdentityProviderSessions sessions;

  public AssignInstitutionalRolesService(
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

  public InstitutionalUser assign(AssignInstitutionalRolesCommand command) {
    Objects.requireNonNull(command, "command");
    return telemetry.observe(
        IdentityOperation.ASSIGN_INSTITUTIONAL_ROLES,
        () -> {
          var change = transactions.required(() -> assignAtomically(command));
          // External call outside the transaction: the local denial never depends on the provider.
          sessions.terminateSessions(change.sessionsToEnd());
          return change.result();
        });
  }

  private record Change(InstitutionalUser result, OidcIdentity sessionsToEnd) {}

  private Change assignAtomically(AssignInstitutionalRolesCommand command) {
    Instant now = clock.instant();
    // Authorization comes first: a replay by an actor who lost the role is denied too.
    SuperAdministratorGuard.require(accounts, command.actorAccountId(), now);

    var key =
        new CommandKey(
            command.actorAccountId().toString(), IDEMPOTENCY_OPERATION, command.commandId());
    var digest = requestDigest(command);
    boolean replay = receipts.claim(key, digest) instanceof CommandClaim.Completed;
    var account =
        accounts
            .findById(command.targetAccountId())
            .orElseThrow(() -> new AccountNotFoundException(command.targetAccountId()));
    // Assignment ids derive from the command, so a replay returns the original result.
    List<UUID> ids =
        IntStream.range(0, command.assignments().size())
            .mapToObj(index -> assignmentId(command, index))
            .toList();
    if (replay) {
      return new Change(
          result(
              account.id(),
              ids.stream().map(id -> asGranted(byId(account, id))).toList(),
              command.expectedVersion() + 1),
          account.oidcIdentity());
    }
    if (account.version() != command.expectedVersion()) {
      throw new OptimisticConcurrencyException(account.id(), command.expectedVersion());
    }

    var requested =
        IntStream.range(0, ids.size())
            .mapToObj(index -> toAssignment(command, index, ids.get(index), now))
            .toList();
    List<String> affected =
        Stream.concat(
                account.assignments().stream().filter(existing -> existing.revokedAt() == null),
                requested.stream())
            .map(item -> InstitutionalScope.format(item.scopeType(), item.scopeRef()))
            .distinct()
            .toList();
    account.replaceAssignments(requested, now);
    accounts.save(account, command.expectedVersion());
    securityEvents.append(
        UUID.randomUUID(), account.id(), "ROLE_ASSIGNMENT_REPLACED", "SUCCESS", now, null);
    // One fact per version: several affected scopes widen to the GLOBAL sentinel (nil uuid),
    // ADR-0011.
    outbox.append(
        UUID.randomUUID(),
        "RoleAssignmentChanged",
        1,
        account.id(),
        account.version(),
        now,
        Map.of(
            "accountRef", account.id().toString(),
            "authorizationVersion", Long.toString(account.version()),
            "affectedScopeRef", affectedScopeRef(affected)));
    receipts.complete(key, digest, account.id());
    return new Change(result(account.id(), requested, account.version()), account.oidcIdentity());
  }

  /** Nil uuid means GLOBAL or several scopes: consumers drop everything (ADR-0011). */
  static final String GLOBAL_SCOPE_REF = "00000000-0000-0000-0000-000000000000";

  /** Contract requires a uuid: a single scope whose reference is a uuid, otherwise the sentinel. */
  private static String affectedScopeRef(List<String> affected) {
    if (affected.size() == 1) {
      var scope = InstitutionalScope.parse(affected.get(0));
      try {
        return UUID.fromString(scope.ref()).toString();
      } catch (IllegalArgumentException notUuid) {
        return GLOBAL_SCOPE_REF;
      }
    }
    return GLOBAL_SCOPE_REF;
  }

  private static InstitutionalUser result(
      UUID accountId, List<RoleAssignment> roles, long version) {
    // Only active accounts accept assignments, so that was the status when the command ran.
    return new InstitutionalUser(accountId, AccountStatus.ACTIVE, roles, version);
  }

  /** A later replacement may have revoked it; the original result had no revocation. */
  private static RoleAssignment asGranted(RoleAssignment stored) {
    return new RoleAssignment(
        stored.id(),
        stored.role(),
        stored.scopeType(),
        stored.scopeRef(),
        stored.validFrom(),
        stored.validUntil(),
        null,
        stored.grantedByRef());
  }

  private static RoleAssignment byId(IdentityAccount account, UUID id) {
    return account.assignments().stream()
        .filter(assignment -> assignment.id().equals(id))
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("completed command lost its assignment"));
  }

  private static RoleAssignment toAssignment(
      AssignInstitutionalRolesCommand command, int index, UUID id, Instant now) {
    var item = command.assignments().get(index);
    return new RoleAssignment(
        id,
        item.role(),
        item.scope().type(),
        item.scope().ref(),
        item.validFrom() == null ? now : item.validFrom(),
        item.validUntil(),
        null,
        command.actorAccountId().toString());
  }

  private static UUID assignmentId(AssignInstitutionalRolesCommand command, int index) {
    String seed = command.actorAccountId() + "\n" + command.commandId() + "\n" + index;
    return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
  }

  private static String requestDigest(AssignInstitutionalRolesCommand command) {
    // Order is significant because assignment ids derive from the position in the request.
    String canonical =
        command.targetAccountId()
            + "\n"
            + command.expectedVersion()
            + "\n"
            + command.assignments().stream()
                .map(
                    item ->
                        String.join(
                            "|",
                            item.role().name(),
                            item.scope().text(),
                            String.valueOf(item.validFrom()),
                            String.valueOf(item.validUntil())))
                .collect(Collectors.joining("\n"));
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
