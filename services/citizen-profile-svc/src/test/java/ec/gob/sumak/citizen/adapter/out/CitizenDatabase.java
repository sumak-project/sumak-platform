package ec.gob.sumak.citizen.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Synthetic PostgreSQL with the same role layout as infra/local/postgres/init-owners.sh (owner,
 * migration and runtime roles per database) and the service migrations applied as the migration
 * role. Passwords exist only inside the throwaway container.
 */
public final class CitizenDatabase {
  static final String RUNTIME_USER = "citizen_runtime";
  static final String RUNTIME_PASSWORD = "synthetic-citizen-runtime";
  static final String MIGRATION_USER = "citizen_migration";
  static final String MIGRATION_PASSWORD = "synthetic-citizen-migration";
  static final String DATABASE = "sumak_citizen";
  static final String OTHER_DATABASE = "sumak_config";

  private CitizenDatabase() {}

  public static void bootstrapRoles(PostgreSQLContainer<?> postgres) throws SQLException {
    try (var connection = admin(postgres, "postgres");
        var statement = connection.createStatement()) {
      for (String owner : new String[] {"citizen", "config"}) {
        String password = owner.equals("citizen") ? "" : "synthetic-config";
        statement.execute("CREATE ROLE " + owner + "_owner NOLOGIN");
        statement.execute("GRANT " + owner + "_owner TO CURRENT_USER WITH INHERIT TRUE, SET TRUE");
        String migration = owner.equals("citizen") ? MIGRATION_PASSWORD : password;
        String runtime = owner.equals("citizen") ? RUNTIME_PASSWORD : password;
        statement.execute(
            "CREATE ROLE "
                + owner
                + "_migration LOGIN PASSWORD '"
                + migration
                + "' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT");
        statement.execute(
            "CREATE ROLE "
                + owner
                + "_runtime LOGIN PASSWORD '"
                + runtime
                + "' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT");
        statement.execute("CREATE DATABASE sumak_" + owner + " OWNER " + owner + "_owner");
        statement.execute("REVOKE CONNECT, TEMPORARY ON DATABASE sumak_" + owner + " FROM PUBLIC");
        statement.execute(
            "GRANT CONNECT ON DATABASE sumak_"
                + owner
                + " TO "
                + owner
                + "_migration, "
                + owner
                + "_runtime");
        statement.execute("GRANT " + owner + "_owner TO " + owner + "_migration");
      }
    }
    try (var connection = admin(postgres, DATABASE);
        var statement = connection.createStatement()) {
      statement.execute(
          "ALTER DEFAULT PRIVILEGES FOR ROLE citizen_owner IN SCHEMA public GRANT SELECT, INSERT,"
              + " UPDATE, DELETE ON TABLES TO citizen_runtime");
      statement.execute("GRANT USAGE, CREATE ON SCHEMA public TO citizen_owner");
    }
  }

  public static void migrate(PostgreSQLContainer<?> postgres) {
    var result =
        Flyway.configure()
            .dataSource(url(postgres, DATABASE), MIGRATION_USER, MIGRATION_PASSWORD)
            .initSql("SET ROLE citizen_owner")
            .locations("classpath:db/migration")
            .load()
            .migrate();
    assertThat(result.success).isTrue();
  }

  static String url(PostgreSQLContainer<?> postgres, String database) {
    return "jdbc:postgresql://"
        + postgres.getHost()
        + ":"
        + postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
        + "/"
        + database;
  }

  public static DataSource runtimeDataSource(PostgreSQLContainer<?> postgres) {
    return new DriverManagerDataSource(url(postgres, DATABASE), RUNTIME_USER, RUNTIME_PASSWORD);
  }

  static Connection asRuntime(PostgreSQLContainer<?> postgres) throws SQLException {
    return DriverManager.getConnection(url(postgres, DATABASE), RUNTIME_USER, RUNTIME_PASSWORD);
  }

  static Connection asRuntimeOn(PostgreSQLContainer<?> postgres, String database)
      throws SQLException {
    return DriverManager.getConnection(url(postgres, database), RUNTIME_USER, RUNTIME_PASSWORD);
  }

  static Connection admin(PostgreSQLContainer<?> postgres, String database) throws SQLException {
    return DriverManager.getConnection(
        url(postgres, database), postgres.getUsername(), postgres.getPassword());
  }
}
