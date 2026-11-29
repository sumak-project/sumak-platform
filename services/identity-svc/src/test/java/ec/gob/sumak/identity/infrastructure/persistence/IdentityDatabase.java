package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Synthetic PostgreSQL prepared with the real DEV role bootstrap, migrated by the migration role
 * and used through the runtime role. Passwords exist only inside the throwaway container.
 */
final class IdentityDatabase {

  private static final String RUNTIME_USER = "identity_runtime";
  private static final String RUNTIME_PASSWORD = "synthetic-identity-runtime";
  private static final String MIGRATION_USER = "identity_migration";
  private static final String MIGRATION_PASSWORD = "synthetic-identity-migration";

  private static final Path BOOTSTRAP =
      Path.of("../../infra/accounts/sumak-dev/us-east-1/dev/postgresql/bootstrap.sql");

  private final PostgreSQLContainer<?> postgres;

  private IdentityDatabase(PostgreSQLContainer<?> postgres) {
    this.postgres = postgres;
  }

  static IdentityDatabase prepare(PostgreSQLContainer<?> postgres)
      throws IOException, InterruptedException {
    postgres.copyFileToContainer(MountableFile.forHostPath(BOOTSTRAP), "/tmp/bootstrap.sql");
    var result =
        postgres.execInContainer(
            "psql",
            "-U",
            postgres.getUsername(),
            "-d",
            "postgres",
            "-v",
            "identity_migration_password=" + MIGRATION_PASSWORD,
            "-v",
            "identity_runtime_password=" + RUNTIME_PASSWORD,
            "-v",
            "config_migration_password=synthetic-config-migration",
            "-v",
            "config_runtime_password=synthetic-config-runtime",
            "-f",
            "/tmp/bootstrap.sql");
    assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    var database = new IdentityDatabase(postgres);
    var flyway =
        Flyway.configure()
            .dataSource(database.url(), MIGRATION_USER, MIGRATION_PASSWORD)
            .initSql("SET ROLE identity_owner")
            .locations("classpath:db/migration")
            .load();
    assertThat(flyway.migrate().success).isTrue();
    return database;
  }

  DataSource runtimeDataSource() {
    return new DriverManagerDataSource(url(), RUNTIME_USER, RUNTIME_PASSWORD);
  }

  Connection asRuntime() throws SQLException {
    return DriverManager.getConnection(url(), RUNTIME_USER, RUNTIME_PASSWORD);
  }

  Connection asRuntime(String databaseName) throws SQLException {
    return DriverManager.getConnection(url(databaseName), RUNTIME_USER, RUNTIME_PASSWORD);
  }

  Connection asMigration(String databaseName) throws SQLException {
    return DriverManager.getConnection(url(databaseName), MIGRATION_USER, MIGRATION_PASSWORD);
  }

  /** The other owner's runtime role, the positive control of the cross-owner denial. */
  Connection asConfigRuntime(String databaseName) throws SQLException {
    return DriverManager.getConnection(
        url(databaseName), "config_runtime", "synthetic-config-runtime");
  }

  List<String> select(String sql) throws SQLException {
    try (var connection = asRuntime();
        var statement = connection.createStatement();
        var result = statement.executeQuery(sql)) {
      var values = new ArrayList<String>();
      while (result.next()) {
        values.add(result.getString(1));
      }
      return values;
    }
  }

  long count(String sql) throws SQLException {
    return Long.parseLong(select(sql).getFirst());
  }

  void execute(String sql) throws SQLException {
    try (var connection = asRuntime();
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  void executeAsAdmin(String sql) throws SQLException {
    try (var connection =
            DriverManager.getConnection(url(), postgres.getUsername(), postgres.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private String url() {
    return url("sumak_identity");
  }

  private String url(String databaseName) {
    return "jdbc:postgresql://"
        + postgres.getHost()
        + ":"
        + postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
        + "/"
        + databaseName;
  }
}
