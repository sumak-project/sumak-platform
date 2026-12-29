package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.CallerAuthority;
import ec.gob.sumak.media.application.port.CallerRejectedException;
import ec.gob.sumak.media.application.port.CallerRejectedException.Reason;
import ec.gob.sumak.media.application.port.InstitutionalRole;
import ec.gob.sumak.media.domain.ResourceKind;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authorizes media actions with the roles held by Identity. Every role may confirm its own uploads
 * (a citizen only for incident evidence); creating an upload needs the role that owns the resource
 * kind (or the super administrator). Scope is not evaluated yet: the resource is not known at
 * upload time.
 */
public final class AuthorizeMediaAccessService {
  private static final Logger LOG = LoggerFactory.getLogger(AuthorizeMediaAccessService.class);

  private final CallerAuthority authority;

  public AuthorizeMediaAccessService(CallerAuthority authority) {
    this.authority = Objects.requireNonNull(authority, "authority");
  }

  /** Any active institutional role. */
  public Caller requireInstitutional(String accessToken) {
    var caller = caller(accessToken);
    if (caller.roles().isEmpty()) {
      throw denied("authorize_media");
    }
    return caller;
  }

  /**
   * The validation worker. Until a machine role exists in Identity, only the super administrator
   * grant is accepted; every other caller, citizens included, is refused.
   */
  public Caller requireProcessor(String accessToken) {
    var caller = caller(accessToken);
    boolean allowed =
        caller.roles().stream().anyMatch(g -> g.role() == InstitutionalRole.SUPER_ADMINISTRATOR);
    if (!allowed) {
      throw denied("authorize_validation");
    }
    return caller;
  }

  static void requireUploadRole(Caller caller, ResourceKind kind) {
    var owners = owners(kind);
    boolean allowed = caller.roles().stream().anyMatch(grant -> owners.contains(grant.role()));
    if (!allowed) {
      throw denied("authorize_upload");
    }
  }

  private static Set<InstitutionalRole> owners(ResourceKind kind) {
    return switch (kind) {
      case INCIDENT ->
          Set.of(
              InstitutionalRole.SUPER_ADMINISTRATOR,
              InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR,
              InstitutionalRole.CITIZEN);
      case WORK ->
          Set.of(
              InstitutionalRole.SUPER_ADMINISTRATOR,
              InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR);
      case REPORT ->
          Set.of(
              InstitutionalRole.SUPER_ADMINISTRATOR,
              InstitutionalRole.SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION);
      case REGISTRY -> Set.of(InstitutionalRole.SUPER_ADMINISTRATOR);
    };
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
        .log("caller lacks the required institutional role");
    return new CallerRejectedException(Reason.PERMISSION_DENIED);
  }
}
