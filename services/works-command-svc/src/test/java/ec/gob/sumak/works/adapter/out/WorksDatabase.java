package ec.gob.sumak.works.adapter.out;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Synthetic PostgreSQL with the platform role layout (owner, migration and runtime) and the service
 * migrations applied as the migration role. Passwords exist only inside the throwaway container.
 */
final class WorksDatabase {
  static final String DATABASE = "sumak_works_write";
  static final String RUNTIME_USER = "works_runtime";
  static final String RUNTIME_PASSWORD = "synthetic-works-runtime";
  private static final String MIGRATION_PASSWORD = "synthetic-works-migration";

  private WorksDatabase() {}

  static void prepare(PostgreSQLContainer<?> postgres) throws SQLException {
    execute(
        postgres,
        "postgres",
        "CREATE ROLE works_owner NOLOGIN",
        "GRANT works_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE",
        "CREATE ROLE works_migration LOGIN PASSWORD '" + MIGRATION_PASSWORD + "' NOINHERIT",
        "CREATE ROLE works_runtime LOGIN PASSWORD '" + RUNTIME_PASSWORD + "' NOINHERIT",
        "GRANT works_owner TO works_migration",
        "CREATE DATABASE " + DATABASE + " OWNER works_owner");
    execute(
        postgres,
        DATABASE,
        "ALTER DEFAULT PRIVILEGES FOR ROLE works_owner IN SCHEMA public GRANT SELECT, INSERT,"
            + " UPDATE, DELETE ON TABLES TO works_runtime",
        "GRANT USAGE, CREATE ON SCHEMA public TO works_owner");
    Flyway.configure()
        .dataSource(url(postgres), "works_migration", MIGRATION_PASSWORD)
        .initSql("SET ROLE works_owner")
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
