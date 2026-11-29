package ec.gob.sumak.config.application;

import ec.gob.sumak.config.application.port.CallerAuthority;
import ec.gob.sumak.config.application.port.CallerRejectedException;
import ec.gob.sumak.config.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.config.application.port.InstitutionalRole;
import ec.gob.sumak.config.application.port.RoleGrant;
import java.util.List;
import java.util.Objects;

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
    if (roles(accessToken).isEmpty()) {
      throw new CallerRejectedException(Reason.PERMISSION_DENIED);
    }
  }

  /** Only the Super Administrator may change age thresholds. */
  public void requireAgeThresholdUpdate(String accessToken) {
    boolean allowed =
        roles(accessToken).stream()
            .anyMatch(grant -> grant.role() == InstitutionalRole.SUPER_ADMINISTRATOR);
    if (!allowed) {
      throw new CallerRejectedException(Reason.PERMISSION_DENIED);
    }
  }

  private List<RoleGrant> roles(String accessToken) {
    if (accessToken == null || accessToken.isBlank()) {
      throw new CallerRejectedException(Reason.UNAUTHENTICATED);
    }
    return authority.activeRoles(accessToken);
  }
}
