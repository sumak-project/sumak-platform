package ec.gob.sumak.voteeligibility.query;

/**
 * Query module of vote-eligibility-svc (ADR-0014). The read side is a separate module from the
 * command side (the {@code domain}, {@code application} and {@code adapter} packages): it must
 * never import them, JPA or PostgreSQL access. It is empty in slice 1 (no query exists yet). It is
 * enabled by the Spring profile {@value #PROFILE}; the command side uses {@value #COMMAND_PROFILE}.
 * The boundary is enforced by {@code CqrsSeparationTest}.
 */
public final class QueryModule {
  /** Spring profile that activates the query module. */
  public static final String PROFILE = "query";

  /** Spring profile that activates the command module. */
  public static final String COMMAND_PROFILE = "command";

  private QueryModule() {}
}
