package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityAlreadyLinkedException;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.application.port.StaffSubjectNotProvisionedException;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Links an already provisioned institutional subject to a new pending staff account (RF-AUTH-18).
 * The initial role takes effect only once the account is activated.
 */
public final class LinkInstitutionalUserService {
  public static final String IDEMPOTENCY_OPERATION = "LinkInstitutionalUser";

  private final IdentityAccountRepository accounts;
  private final IdentityPersonLinkRepository personLinks;
  private final StaffDirectory directory;
  private final CommandReceiptRepository receipts;
  private final IdentityEventOutbox outbox;
  private final IdentitySecurityEventLog securityEvents;
  private final IdentityTransaction transactions;
  private final Clock clock;
  private final IdentityOperationTelemetry telemetry;

  public LinkInstitutionalUserService(
      IdentityAccountRepository accounts,
      IdentityPersonLinkRepository personLinks,
      StaffDirectory directory,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.personLinks = Objects.requireNonNull(personLinks, "personLinks");
    this.directory = Objects.requireNonNull(directory, "directory");
    this.receipts = Objects.requireNonNull(receipts, "receipts");
    this.outbox = Objects.requireNonNull(outbox, "outbox");
    this.securityEvents = Objects.requireNonNull(securityEvents, "securityEvents");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
  }

  public InstitutionalUser link(LinkInstitutionalUserCommand command) {
    Objects.requireNonNull(command, "command");
    return telemetry.observe(
        IdentityOperation.LINK_INSTITUTIONAL_USER,
        () -> transactions.required(() -> linkAtomically(command)));
  }

  private InstitutionalUser linkAtomically(LinkInstitutionalUserCommand command) {
    // PostgreSQL keeps microseconds; a replay must read back the instant first returned.
    Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    // Authorization comes first: a replay by an actor who lost the role is denied too.
    SuperAdministratorGuard.require(accounts, command.actorAccountId(), now);

    var key =
        new CommandKey(
            command.actorAccountId().toString(), IDEMPOTENCY_OPERATION, command.commandId());
    var digest = requestDigest(command);
    // The assignment id derives from the command, so a replay returns the original result.
    UUID assignmentId = assignmentId(command);
    if (receipts.claim(key, digest) instanceof CommandClaim.Completed completed) {
      return replayed(completed.resourceRef(), assignmentId);
    }

    var identity = new OidcIdentity(command.issuer(), command.staffSubject());
    if (accounts.existsByOidcIdentity(identity)) {
      throw new IdentityAlreadyLinkedException();
    }
    var proof = directory.verify(identity).orElseThrow(StaffSubjectNotProvisionedException::new);
    if (personLinks.existsByStaffDirectoryRef(proof.staffDirectoryRef())) {
      throw new IdentityAlreadyLinkedException();
    }

    var initial =
        new RoleAssignment(
            assignmentId,
            command.initialRole(),
            command.scope().type(),
            command.scope().ref(),
            now,
            null,
            null,
            command.actorAccountId().toString());
    var account = IdentityAccount.linkInstitutional(UUID.randomUUID(), identity, initial);
    accounts.save(account, -1);
    personLinks.addStaffLink(account.id(), proof);
    securityEvents.append(UUID.randomUUID(), account.id(), "IDENTITY_LINKED", "SUCCESS", now, null);
    outbox.append(
        UUID.randomUUID(),
        "IdentityLinked",
        1,
        account.id(),
        account.version(),
        now,
        Map.of(
            "accountRef", account.id().toString(),
            "channel", eventChannel(account.channel()),
            "status", account.status().name(),
            "version", Long.toString(account.version())));
    receipts.complete(key, digest, account.id());
    return new InstitutionalUser(
        account.id(), account.status(), List.of(initial), account.version());
  }

  /** The original result, whatever happened to the account afterwards. */
  private InstitutionalUser replayed(UUID accountId, UUID assignmentId) {
    var granted =
        accounts.findById(accountId).stream()
            .flatMap(account -> account.assignments().stream())
            .filter(assignment -> assignment.id().equals(assignmentId))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("completed command lost its assignment"));
    var original =
        new RoleAssignment(
            granted.id(),
            granted.role(),
            granted.scopeType(),
            granted.scopeRef(),
            granted.validFrom(),
            granted.validUntil(),
            null,
            granted.grantedByRef());
    return new InstitutionalUser(
        accountId, AccountStatus.PENDING, List.of(original), IdentityAccount.INITIAL_VERSION);
  }

  private static UUID assignmentId(LinkInstitutionalUserCommand command) {
    String seed = command.actorAccountId() + "\n" + command.commandId() + "\nlink";
    return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
  }

  private static String requestDigest(LinkInstitutionalUserCommand command) {
    // Length prefixes keep free-text fields from colliding across boundaries.
    String canonical =
        command.issuer().length()
            + ":"
            + command.issuer()
            + command.staffSubject().length()
            + ":"
            + command.staffSubject()
            + command.initialRole().name()
            + "|"
            + command.scope().text()
            + "|"
            + command.expectedVersion();
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is unavailable", exception);
    }
  }

  /**
   * Contract enum of {@code IdentityLinked.channel}; every staff account is an admin web user
   * (ADR-0011).
   */
  private static String eventChannel(IdentityChannel channel) {
    return switch (channel) {
      case CITIZEN -> "CITIZEN";
      case STAFF -> "ADMIN_WEB";
    };
  }
}
