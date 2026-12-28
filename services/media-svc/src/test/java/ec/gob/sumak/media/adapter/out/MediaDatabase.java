package ec.gob.sumak.media.adapter.out;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Synthetic PostgreSQL with the platform role layout (owner, migration and runtime) and the service
 * migrations applied as the migration role. Passwords exist only inside the throwaway container.
 */
final class MediaDatabase {
  static final String DATABASE = "sumak_media";
  static final String RUNTIME_USER = "media_runtime";
  static final String RUNTIME_PASSWORD = "synthetic-media-runtime";
  private static final String MIGRATION_PASSWORD = "synthetic-media-migration";

  private MediaDatabase() {}

  static void prepare(PostgreSQLContainer<?> postgres) throws SQLException {
    execute(
        postgres,
        "postgres",
        "CREATE ROLE media_owner NOLOGIN",
        "GRANT media_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE",
        "CREATE ROLE media_migration LOGIN PASSWORD '" + MIGRATION_PASSWORD + "' NOINHERIT",
        "CREATE ROLE media_runtime LOGIN PASSWORD '" + RUNTIME_PASSWORD + "' NOINHERIT",
        "GRANT media_owner TO media_migration",
        "CREATE DATABASE " + DATABASE + " OWNER media_owner");
    execute(
        postgres,
        DATABASE,
        "ALTER DEFAULT PRIVILEGES FOR ROLE media_owner IN SCHEMA public GRANT SELECT, INSERT,"
            + " UPDATE, DELETE ON TABLES TO media_runtime",
        "GRANT USAGE, CREATE ON SCHEMA public TO media_owner");
    Flyway.configure()
        .dataSource(url(postgres), "media_migration", MIGRATION_PASSWORD)
        .initSql("SET ROLE media_owner")
        .locations("classpath:db/migration")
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
