package ec.gob.sumak.works.application;

import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.CallerAuthority;
import ec.gob.sumak.works.application.port.CallerRejectedException;
import ec.gob.sumak.works.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.domain.Work;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authorizes works actions with the roles held by Identity. Publishing needs the Works and Finance
 * Administrator role with a scope that covers the work: {@code GLOBAL}, its parish or itself.
 */
public final class AuthorizeWorksAccessService {
  private static final Logger LOG = LoggerFactory.getLogger(AuthorizeWorksAccessService.class);

  private final CallerAuthority authority;

  public AuthorizeWorksAccessService(CallerAuthority authority) {
    this.authority = Objects.requireNonNull(authority, "authority");
  }

  /** Listing published works needs any active institutional role. */
  public Caller requireRead(String accessToken) {
    var caller = caller(accessToken);
    if (caller.roles().isEmpty()) {
      throw denied("authorize_read");
    }
    return caller;
  }

  /** First check of a publication; the scope is checked once the work is known. */
  public Caller requirePublisher(String accessToken) {
    var caller = caller(accessToken);
    if (caller.roles().stream()
        .noneMatch(g -> g.role() == InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR)) {
      throw denied("authorize_publish");
    }
    return caller;
  }

  /** Public works are readable by any authenticated account, citizens included. */
  public void requireAuthenticated(String accessToken) {
    if (accessToken == null || accessToken.isBlank()) {
      LOG.atWarn()
          .addKeyValue("operation", "authenticate_public_reader")
          .addKeyValue("error_code", "UNAUTHENTICATED")
          .log("request without an access token rejected");
      throw new CallerRejectedException(Reason.UNAUTHENTICATED);
    }
  }

  /** Creating a work needs the manager role over its parish. */
  static void requireParishScope(Caller caller, java.util.UUID parishRef) {
    boolean covered =
        caller.roles().stream()
            .filter(g -> g.role() == InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR)
            .anyMatch(g -> g.scope().equals("GLOBAL") || g.scope().equals("GEO:" + parishRef));
    if (!covered) {
      throw denied("authorize_manage_scope");
    }
  }

  static void requireScope(Caller caller, Work work) {
    boolean covered =
        caller.roles().stream()
            .filter(g -> g.role() == InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR)
            .anyMatch(
                g ->
                    g.scope().equals("GLOBAL")
                        || g.scope().equals("GEO:" + work.parishRef())
                        || g.scope().equals("WORKS:" + work.id()));
    if (!covered) {
      throw denied("authorize_publish_scope");
    }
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
