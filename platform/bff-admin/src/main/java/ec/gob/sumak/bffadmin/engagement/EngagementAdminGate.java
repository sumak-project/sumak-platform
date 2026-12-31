package ec.gob.sumak.bffadmin.engagement;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.identity.IdentityBackend;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Decides who may manage engagement content. engagement-svc only knows the service credential of
 * this BFF, so the role check lives here: the caller must hold, with {@code GLOBAL} scope, the
 * super administrator or the social communication and citizen participation role, as identity-svc
 * reports them for the forwarded token. Anything else is {@code FORBIDDEN}; no backend call of the
 * operation is made before this succeeds.
 */
public final class EngagementAdminGate {
  private static final Logger LOG = LoggerFactory.getLogger(EngagementAdminGate.class);
  private static final String GLOBAL = "GLOBAL";
  private static final Set<InstitutionalRole> ROLES =
      Set.of(
          InstitutionalRole.INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR,
          InstitutionalRole.INSTITUTIONAL_ROLE_SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION);

  private final IdentityBackend identity;

  EngagementAdminGate(IdentityBackend identity) {
    this.identity = identity;
  }

  /** Completes when the caller may manage engagement content; otherwise fails with FORBIDDEN. */
  public Mono<Void> require(CallContext caller) {
    return identity
        .myAdminIdentity(caller)
        .flatMap(
            me -> {
              boolean allowed =
                  me.getRolesList().stream()
                      .anyMatch(r -> ROLES.contains(r.getRole()) && GLOBAL.equals(r.getScope()));
              if (allowed) {
                return Mono.<Void>empty();
              }
              LOG.atWarn()
                  .addKeyValue("operation", "engagement_admin_gate")
                  .addKeyValue("correlation_id", caller.correlationId())
                  .addKeyValue("error_code", ApiError.Code.FORBIDDEN.name())
                  .log("caller lacks the engagement administration role");
              return Mono.<Void>error(new ApiError(ApiError.Code.FORBIDDEN));
            });
  }
}
