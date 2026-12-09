package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.OptimisticConcurrencyException;
import ec.gob.sumak.identity.application.port.StaffLoginClaims;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Activates a {@code PRE_REGISTERED} account at the staff member's first login. A token exists only
 * after the identity provider completed its required actions (including the forced password
 * change), so a valid token is the evidence that the first login finished. The login name is turned
 * into the opaque registry reference and never stored or logged.
 */
public final class ActivateStaffAtFirstLoginService implements FirstLoginActivation {
  private static final Pattern NATIONAL_ID = Pattern.compile("[0-9]{10}");

  private final StaffLoginClaims claims;
  private final StaffReference references;
  private final IdentityAccountRepository accounts;
  private final IdentityPersonLinkRepository personLinks;
  private final IdentitySecurityEventLog securityEvents;
  private final IdentityTransaction transactions;
  private final Clock clock;
  private final IdentityOperationTelemetry telemetry;

  public ActivateStaffAtFirstLoginService(
      StaffLoginClaims claims,
      StaffReference references,
      IdentityAccountRepository accounts,
      IdentityPersonLinkRepository personLinks,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    this.claims = Objects.requireNonNull(claims, "claims");
    this.references = Objects.requireNonNull(references, "references");
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.personLinks = Objects.requireNonNull(personLinks, "personLinks");
    this.securityEvents = Objects.requireNonNull(securityEvents, "securityEvents");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
  }

  @Override
  public Optional<AuthenticatedCaller> activate(String accessToken, OidcIdentity identity) {
    Objects.requireNonNull(identity, "identity");
    return telemetry.observe(
        IdentityOperation.ACTIVATE_STAFF_FIRST_LOGIN,
        () -> transactions.required(() -> activateAtomically(accessToken, identity)));
  }

  private Optional<AuthenticatedCaller> activateAtomically(
      String accessToken, OidcIdentity identity) {
    var loginName =
        claims.loginName(accessToken).filter(name -> NATIONAL_ID.matcher(name).matches());
    if (loginName.isEmpty()) {
      return Optional.empty();
    }
    var accountId = personLinks.findAccountIdByStaffDirectoryRef(references.of(loginName.get()));
    var account = accountId.flatMap(accounts::findById);
    if (account.isEmpty() || account.get().status() != AccountStatus.PRE_REGISTERED) {
      return Optional.empty();
    }
    var pending = account.get();
    long expected = pending.version();
    pending.activateAtFirstLogin(identity);
    try {
      accounts.save(pending, expected);
    } catch (OptimisticConcurrencyException concurrent) {
      // Another request activated it first; the caller retries and finds the active account.
      return Optional.empty();
    }
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    securityEvents.append(
        UUID.randomUUID(), pending.id(), "STAFF_FIRST_LOGIN_ACTIVATED", "SUCCESS", now, null);
    return Optional.of(new AuthenticatedCaller(pending.id(), pending.channel()));
  }
}
