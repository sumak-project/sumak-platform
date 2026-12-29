package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.port.Caller;
import ec.gob.sumak.budget.application.port.CallerAuthority;
import ec.gob.sumak.budget.application.port.CallerRejectedException;
import ec.gob.sumak.budget.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.budget.application.port.InstitutionalRole;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authorizes budget actions with the roles held by Identity. Writing needs the Works and Finance
 * Administrator role scoped {@code GLOBAL} (the budget is municipal); reading needs any
 * institutional role.
 */
public final class AuthorizeBudgetAccessService {
  private static final Logger LOG = LoggerFactory.getLogger(AuthorizeBudgetAccessService.class);

  private final CallerAuthority authority;

  public AuthorizeBudgetAccessService(CallerAuthority authority) {
    this.authority = Objects.requireNonNull(authority, "authority");
  }

  /** Reading published budgets needs any active institutional role. */
  public Caller requireRead(String accessToken) {
    var caller = caller(accessToken);
    if (caller.roles().isEmpty()) {
      throw denied("authorize_read");
    }
    return caller;
  }

  /** Every write command needs the finance administrator role with the municipal scope. */
  public Caller requireWriter(String accessToken) {
    var caller = caller(accessToken);
    boolean allowed =
        caller.roles().stream()
            .anyMatch(
                g ->
                    g.role() == InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR
                        && g.scope().equals("GLOBAL"));
    if (!allowed) {
      throw denied("authorize_write");
    }
    return caller;
  }

  private Caller caller(String accessToken) {
    if (accessToken == null || accessToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "authenticate_caller")
          .addKeyValue("error_code", "UNAUTHENTICATED")
          .log("request without an access token rejected");
      throw new CallerRejectedException(Reason.UNAUTHENTICATED);
    }
    return authority.authenticate(accessToken);
  }

  private static CallerRejectedException denied(String operation) {
    LOG.atWarn()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "PERMISSION_DENIED")
        .log("caller lacks the required institutional role or scope");
    return new CallerRejectedException(Reason.PERMISSION_DENIED);
  }
}
