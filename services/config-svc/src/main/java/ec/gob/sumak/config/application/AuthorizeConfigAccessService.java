package ec.gob.sumak.config.application;

import ec.gob.sumak.config.application.port.Caller;
import ec.gob.sumak.config.application.port.CallerAuthority;
import ec.gob.sumak.config.application.port.CallerRejectedException;
import ec.gob.sumak.config.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.config.application.port.InstitutionalRole;
import java.util.Objects;
import java.util.UUID;

/**
 * Authorizes configuration actions with the roles held by Identity. Parameters apply to the whole
 * canton and no narrower scope rule is approved, so any institutional scope is accepted.
 */
public final class AuthorizeConfigAccessService {
  private final CallerAuthority authority;

  public AuthorizeConfigAccessService(CallerAuthority authority) {
    this.authority = Objects.requireNonNull(authority, "authority");
  }

  /** Reading configuration needs any active institutional role. */
  public void requireRead(String accessToken) {
    if (caller(accessToken).roles().isEmpty()) {
      throw new CallerRejectedException(Reason.PERMISSION_DENIED);
    }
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
      throw new CallerRejectedException(Reason.PERMISSION_DENIED);
    }
    return caller.accountRef();
  }

  private Caller caller(String accessToken) {
    if (accessToken == null || accessToken.isBlank()) {
      throw new CallerRejectedException(Reason.UNAUTHENTICATED);
    }
    return authority.authenticate(accessToken);
  }
}
