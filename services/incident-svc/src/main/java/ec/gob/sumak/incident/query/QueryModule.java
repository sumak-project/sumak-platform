package ec.gob.sumak.incident.query;

/**
 * Query module of incident-svc (ADR-0014). The read side is a separate module from the command side
 * (the {@code domain}, {@code application} and {@code adapter} packages): it must never import
 * them, JPA or PostgreSQL access, and it reads only the DynamoDB read model. It is enabled by the
 * Spring profile {@value #PROFILE}; the command side uses the profile {@value #COMMAND_PROFILE}.
 * Both are active by default (one Deployment); splitting is a Helm values change. The boundary is
 * enforced by {@code CqrsSeparationTest}.
 */
public final class QueryModule {
  /** Spring profile that activates the query module. */
  public static final String PROFILE = "query";

  /** Spring profile that activates the command module. */
  public static final String COMMAND_PROFILE = "command";

  private QueryModule() {}
}
