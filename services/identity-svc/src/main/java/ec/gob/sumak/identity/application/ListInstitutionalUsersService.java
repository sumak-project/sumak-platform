package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.InstitutionalUserDirectory;
import ec.gob.sumak.identity.domain.IdentityAccount;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Super Administrator listing of staff accounts. The cursor is bound to the actor and filters; it
 * is not signed, which is acceptable because every page is authorized again.
 */
public final class ListInstitutionalUsersService {
  private final IdentityAccountRepository accounts;
  private final InstitutionalUserDirectory directory;
  private final IdentityTransaction transactions;
  private final Clock clock;
  private final IdentityOperationTelemetry telemetry;

  public ListInstitutionalUsersService(
      IdentityAccountRepository accounts,
      InstitutionalUserDirectory directory,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.directory = Objects.requireNonNull(directory, "directory");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
  }

  public InstitutionalUsersPage list(InstitutionalUsersQuery query) {
    Objects.requireNonNull(query, "query");
    return telemetry.observe(
        IdentityOperation.LIST_INSTITUTIONAL_USERS, () -> transactions.required(() -> read(query)));
  }

  private InstitutionalUsersPage read(InstitutionalUsersQuery query) {
    Instant now = clock.instant();
    SuperAdministratorGuard.require(accounts, query.actorAccountId(), now);
    UUID after = query.cursor() == null ? null : decode(query);
    // One extra row tells whether another page exists.
    var found = directory.findStaff(query.status(), query.role(), now, after, query.first() + 1);
    var edges =
        found.stream().limit(query.first()).map(account -> edge(query, account, now)).toList();
    return new InstitutionalUsersPage(
        edges,
        edges.isEmpty() ? null : edges.get(edges.size() - 1).cursor(),
        found.size() > query.first());
  }

  private static InstitutionalUsersPage.Edge edge(
      InstitutionalUsersQuery query, IdentityAccount account, Instant now) {
    String raw = binding(query) + "|" + account.id();
    return new InstitutionalUsersPage.Edge(
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(raw.getBytes(StandardCharsets.UTF_8)),
        new InstitutionalUsersPage.AccountSummary(
            account.id(),
            account.hasOidcIdentity() ? account.oidcIdentity().issuer() : "",
            account.hasOidcIdentity() ? account.oidcIdentity().subject() : "",
            account.status(),
            account.activeAssignments(now),
            account.version()));
  }

  private static UUID decode(InstitutionalUsersQuery query) {
    try {
      String raw =
          new String(Base64.getUrlDecoder().decode(query.cursor()), StandardCharsets.UTF_8);
      String prefix = binding(query) + "|";
      if (raw.startsWith(prefix)) {
        return UUID.fromString(raw.substring(prefix.length()));
      }
    } catch (IllegalArgumentException malformed) {
      throw new IllegalArgumentException("invalid cursor", malformed);
    }
    throw new IllegalArgumentException("invalid cursor");
  }

  private static String binding(InstitutionalUsersQuery query) {
    return "v1|" + query.actorAccountId() + "|" + query.status() + "|" + query.role();
  }
}
