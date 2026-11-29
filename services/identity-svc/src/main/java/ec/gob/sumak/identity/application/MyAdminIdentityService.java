package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.AuthorizationDeniedException;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalScope;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Returns the caller's own roles; {@code actorAccountId} comes from the authenticated principal.
 */
public final class MyAdminIdentityService {
  private final IdentityAccountRepository accounts;
  private final IdentityTransaction transactions;
  private final Clock clock;
  private final IdentityOperationTelemetry telemetry;

  public MyAdminIdentityService(
      IdentityAccountRepository accounts,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
  }

  public AdminIdentity get(UUID actorAccountId) {
    Objects.requireNonNull(actorAccountId, "actorAccountId");
    return telemetry.observe(
        IdentityOperation.MY_ADMIN_IDENTITY,
        () -> transactions.required(() -> read(actorAccountId)));
  }

  private AdminIdentity read(UUID actorAccountId) {
    Instant now = clock.instant();
    var account =
        accounts
            .findById(actorAccountId)
            .filter(found -> found.channel() == IdentityChannel.STAFF)
            .filter(found -> found.status() == AccountStatus.ACTIVE)
            .orElseThrow(() -> new AuthorizationDeniedException("no active institutional account"));
    var roles = account.activeAssignments(now);
    return new AdminIdentity(
        account.id(),
        roles,
        InstitutionalAction.effectiveFor(roles.stream().map(RoleAssignment::role).toList()),
        roles.stream()
            .map(role -> InstitutionalScope.format(role.scopeType(), role.scopeRef()))
            .distinct()
            .sorted()
            .toList(),
        account.version());
  }
}
