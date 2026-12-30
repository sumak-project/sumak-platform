package ec.gob.sumak.votetally.query;

/**
 * Query module of vote-tally-svc (ADR-0014). The read side is a separate module from the command
 * side (the {@code domain}, {@code application} and {@code adapter} packages): it must never import
 * them, JPA or PostgreSQL access. It is enabled by the Spring profile {@value #PROFILE}; the
 * command side uses {@value #COMMAND_PROFILE}. Both are active by default. No query exists in slice
 * 1. The boundary is enforced by {@code CqrsSeparationTest}.
 */
public final class QueryModule {
  /** Spring profile that activates the query module. */
  public static final String PROFILE = "query";

  /** Spring profile that activates the command module. */
  public static final String COMMAND_PROFILE = "command";

  private QueryModule() {}
}
