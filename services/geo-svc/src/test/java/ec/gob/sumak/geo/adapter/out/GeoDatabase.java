package ec.gob.sumak.geo.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** PostGIS container with the separated owner, migration and runtime roles. */
public final class GeoDatabase {
  public static final String RUNTIME_USER = "geo_runtime";
  public static final String RUNTIME_PASSWORD = "synthetic-geo-runtime";
  private static final String MIGRATION_USER = "geo_migration";
  private static final String MIGRATION_PASSWORD = "synthetic-geo-migration";
  private static final String DATABASE = "sumak_geo";

  private GeoDatabase() {}

  public static PostgreSQLContainer<?> start() throws SQLException {
    return start("classpath:db/migration", "classpath:db/seed");
  }

  public static PostgreSQLContainer<?> start(String... locations) throws SQLException {
    var postgres =
        new PostgreSQLContainer<>(
            DockerImageName.parse("postgis/postgis:16-3.4-alpine")
                .asCompatibleSubstituteFor("postgres"));
    postgres.start();
    try (var connection = admin(postgres, "postgres");
        var statement = connection.createStatement()) {
      statement.execute("CREATE ROLE geo_owner NOLOGIN");
      statement.execute(
          "CREATE ROLE geo_migration LOGIN NOINHERIT PASSWORD '" + MIGRATION_PASSWORD + "'");
      statement.execute(
          "CREATE ROLE geo_runtime LOGIN NOINHERIT PASSWORD '" + RUNTIME_PASSWORD + "'");
      statement.execute("GRANT geo_owner TO geo_migration");
      statement.execute("CREATE DATABASE sumak_geo OWNER geo_owner");
      statement.execute("REVOKE CONNECT, TEMPORARY ON DATABASE sumak_geo FROM PUBLIC");
      statement.execute("GRANT CONNECT ON DATABASE sumak_geo TO geo_migration, geo_runtime");
    }
    try (var connection = admin(postgres, DATABASE);
        var statement = connection.createStatement()) {
      // The extension needs a privileged role, as on RDS; the migration only checks for it.
      statement.execute("CREATE EXTENSION IF NOT EXISTS postgis");
      statement.execute("GRANT USAGE, CREATE ON SCHEMA public TO geo_owner");
      statement.execute("GRANT USAGE ON SCHEMA public TO geo_runtime");
      statement.execute(
          "ALTER DEFAULT PRIVILEGES FOR ROLE geo_owner IN SCHEMA public GRANT SELECT, INSERT,"
              + " UPDATE, DELETE ON TABLES TO geo_runtime");
    }
    assertThat(migrate(postgres, locations).success).isTrue();
    return postgres;
  }

  public static MigrateResult migrate(PostgreSQLContainer<?> postgres, String... locations) {
    return Flyway.configure()
        .dataSource(url(postgres), MIGRATION_USER, MIGRATION_PASSWORD)
        .initSql("SET ROLE geo_owner")
        .locations(locations)
        .load()
        .migrate();
  }

  public static String url(PostgreSQLContainer<?> postgres) {
    return url(postgres, DATABASE);
  }

  private static String url(PostgreSQLContainer<?> postgres, String database) {
    return "jdbc:postgresql://"
        + postgres.getHost()
        + ":"
        + postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
        + "/"
        + database;
  }

  static Connection admin(PostgreSQLContainer<?> postgres) throws SQLException {
    return admin(postgres, DATABASE);
  }

  private static Connection admin(PostgreSQLContainer<?> postgres, String database)
      throws SQLException {
    return DriverManager.getConnection(
        url(postgres, database), postgres.getUsername(), postgres.getPassword());
  }
}
