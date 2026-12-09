package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.StaffRegistry;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Creates a {@code PRE_REGISTERED} staff account for every registry entry that has none. The import
 * is idempotent (a known reference is skipped), read-only towards the registry, and keeps no
 * national identifier: accounts are linked through an opaque keyed reference. Roles are assigned
 * later by an administrator; the account becomes usable only at its first login.
 */
public final class ImportPreRegisteredStaffService {
  static final String METHOD = "gad-registry";

  private final StaffRegistry registry;
  private final StaffReference references;
  private final IdentityAccountRepository accounts;
  private final IdentityPersonLinkRepository personLinks;
  private final IdentitySecurityEventLog securityEvents;
  private final IdentityTransaction transactions;
  private final Clock clock;
  private final IdentityOperationTelemetry telemetry;

  public ImportPreRegisteredStaffService(
      StaffRegistry registry,
      StaffReference references,
      IdentityAccountRepository accounts,
      IdentityPersonLinkRepository personLinks,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    this.registry = Objects.requireNonNull(registry, "registry");
    this.references = Objects.requireNonNull(references, "references");
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.personLinks = Objects.requireNonNull(personLinks, "personLinks");
    this.securityEvents = Objects.requireNonNull(securityEvents, "securityEvents");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
  }

  public PreRegistrationSummary importAll() {
    return telemetry.observe(IdentityOperation.IMPORT_PRE_REGISTERED_STAFF, this::run);
  }

  private PreRegistrationSummary run() {
    var nationalIds = registry.nationalIds().stream().distinct().toList();
    int created = 0;
    for (String nationalId : nationalIds) {
      String reference = references.of(nationalId);
      if (transactions.required(() -> register(reference))) {
        created++;
      }
    }
    var summary =
        new PreRegistrationSummary(nationalIds.size(), created, nationalIds.size() - created);
    return summary;
  }

  /** True when a new account was created. */
  private boolean register(String reference) {
    if (personLinks.existsByStaffDirectoryRef(reference)) {
      return false;
    }
    // PostgreSQL keeps microseconds.
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    // Derived from the reference so a retried import cannot create a second account.
    var accountId = UUID.nameUUIDFromBytes(reference.getBytes(StandardCharsets.UTF_8));
    var account = IdentityAccount.preRegister(accountId);
    accounts.save(account, -1);
    personLinks.addStaffLink(accountId, new StaffSubjectProof(reference, METHOD, METHOD, now));
    securityEvents.append(
        UUID.randomUUID(), accountId, "STAFF_PRE_REGISTERED", "SUCCESS", now, null);
    return true;
  }
}
