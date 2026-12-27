package ec.gob.sumak.budget.adapter.out;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Synthetic PostgreSQL with the platform role layout (owner, migration and runtime) and the service
 * migrations applied as the migration role. Passwords exist only inside the throwaway container.
 */
final class BudgetDatabase {
  static final String DATABASE = "sumak_budget_write";
  static final String RUNTIME_USER = "budget_runtime";
  static final String RUNTIME_PASSWORD = "synthetic-budget-runtime";
  private static final String MIGRATION_PASSWORD = "synthetic-budget-migration";

  private BudgetDatabase() {}

  static void prepare(PostgreSQLContainer<?> postgres) throws SQLException {
    execute(
        postgres,
        "postgres",
        "CREATE ROLE budget_owner NOLOGIN",
        "GRANT budget_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE",
        "CREATE ROLE budget_migration LOGIN PASSWORD '" + MIGRATION_PASSWORD + "' NOINHERIT",
        "CREATE ROLE budget_runtime LOGIN PASSWORD '" + RUNTIME_PASSWORD + "' NOINHERIT",
        "GRANT budget_owner TO budget_migration",
        "CREATE DATABASE " + DATABASE + " OWNER budget_owner");
    execute(
        postgres,
        DATABASE,
        "ALTER DEFAULT PRIVILEGES FOR ROLE budget_owner IN SCHEMA public GRANT SELECT, INSERT,"
            + " UPDATE, DELETE ON TABLES TO budget_runtime",
        "GRANT USAGE, CREATE ON SCHEMA public TO budget_owner");
    Flyway.configure()
        .dataSource(url(postgres), "budget_migration", MIGRATION_PASSWORD)
        .initSql("SET ROLE budget_owner")
        .locations("classpath:db/migration", "classpath:db/seed")
        .load()
        .migrate();
  }

  static String url(PostgreSQLContainer<?> postgres) {
    return url(postgres, DATABASE);
  }

  static DriverManagerDataSource runtimeDataSource(PostgreSQLContainer<?> postgres) {
    return new DriverManagerDataSource(url(postgres), RUNTIME_USER, RUNTIME_PASSWORD);
  }

  private static String url(PostgreSQLContainer<?> postgres, String database) {
    return "jdbc:postgresql://"
        + postgres.getHost()
        + ":"
        + postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
        + "/"
        + database;
  }

  private static void execute(PostgreSQLContainer<?> postgres, String database, String... sql)
      throws SQLException {
    try (var connection =
            DriverManager.getConnection(
                url(postgres, database), postgres.getUsername(), postgres.getPassword());
        var statement = connection.createStatement()) {
      for (var text : sql) {
        statement.execute(text);
      }
    }
  }
}
