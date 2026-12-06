package ec.gob.sumak.config.application;

import ec.gob.sumak.config.application.port.Caller;
import ec.gob.sumak.config.application.port.CallerAuthority;
import ec.gob.sumak.config.application.port.CallerRejectedException;
import ec.gob.sumak.config.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.config.application.port.InstitutionalRole;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authorizes configuration actions with the roles held by Identity. Parameters apply to the whole
 * canton and no narrower scope rule is approved, so any institutional scope is accepted.
 */
public final class AuthorizeConfigAccessService {
  private static final Logger LOG = LoggerFactory.getLogger(AuthorizeConfigAccessService.class);

  private final CallerAuthority authority;

  public AuthorizeConfigAccessService(CallerAuthority authority) {
    this.authority = Objects.requireNonNull(authority, "authority");
  }

  /** Reading configuration needs any active institutional role. */
  public void requireRead(String accessToken) {
    if (caller(accessToken).roles().isEmpty()) {
      denied("authorize_read");
      throw new CallerRejectedException(Reason.PERMISSION_DENIED);
    }
    LOG.atDebug().addKeyValue("operation", "authorize_read").log("read access granted");
  }

  /**
   * Only the Super Administrator may change age thresholds.
   *
   * @return the account of the authorized caller
   */
  public UUID requireAgeThresholdUpdate(String accessToken) {
    var caller = caller(accessToken);
    boolean allowed =
        caller.roles().stream()
            .anyMatch(grant -> grant.role() == InstitutionalRole.SUPER_ADMINISTRATOR);
    if (!allowed) {
      denied("authorize_age_threshold_update");
      throw new CallerRejectedException(Reason.PERMISSION_DENIED);
    }
    LOG.atDebug()
        .addKeyValue("operation", "authorize_age_threshold_update")
        .log("update access granted");
    return caller.accountRef();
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

  private static void denied(String operation) {
    LOG.atWarn()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "PERMISSION_DENIED")
        .log("caller lacks the required institutional role");
  }
}
