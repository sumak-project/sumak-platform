package ec.gob.sumak.config.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.ConfigServiceApplication;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Synthetic PostgreSQL prepared with the real DEV role bootstrap and migrated by the service's own
 * {@code migration} profile. Passwords exist only inside the throwaway container.
 */
final class ConfigDatabase {

  static final String RUNTIME_USER = "config_runtime";
  static final String RUNTIME_PASSWORD = "synthetic-config-runtime";
  static final String MIGRATION_USER = "config_migration";
  static final String MIGRATION_PASSWORD = "synthetic-config-migration";

  private static final Path BOOTSTRAP =
      Path.of("../../infra/accounts/sumak-dev/us-east-1/dev/postgresql/bootstrap.sql");

  private ConfigDatabase() {}

  static void bootstrapRoles(PostgreSQLContainer<?> postgres)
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
            "identity_migration_password=synthetic-identity-migration",
            "-v",
            "identity_runtime_password=synthetic-identity-runtime",
            "-v",
            "config_migration_password=" + MIGRATION_PASSWORD,
            "-v",
            "config_runtime_password=" + RUNTIME_PASSWORD,
            "-f",
            "/tmp/bootstrap.sql");
    assertThat(result.getExitCode()).as(result.getStderr()).isZero();
  }

  /** Runs the application in its own JVM, proving the one-off migration terminates by itself. */
  static void migrate(PostgreSQLContainer<?> postgres) throws IOException, InterruptedException {
    Path log = Files.createTempFile("config-migration", ".log");
    var builder =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                ConfigServiceApplication.class.getName())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile());
    var environment = builder.environment();
    environment.keySet().removeIf(k -> k.startsWith("SPRING_") || k.startsWith("CONFIG_DB_"));
    environment.put("SPRING_PROFILES_ACTIVE", "migration");
    environment.put("CONFIG_DB_URL", url(postgres));
    environment.put("CONFIG_DB_USERNAME", RUNTIME_USER);
    environment.put("CONFIG_DB_PASSWORD", RUNTIME_PASSWORD);
    environment.put("CONFIG_DB_MIGRATION_USERNAME", MIGRATION_USER);
    environment.put("CONFIG_DB_MIGRATION_PASSWORD", MIGRATION_PASSWORD);
    Process process = builder.start();
    try {
      boolean exited = process.waitFor(90, TimeUnit.SECONDS);
      assertThat(exited).as("migration exits\n%s", Files.readString(log)).isTrue();
      assertThat(process.exitValue()).as(Files.readString(log)).isZero();
    } finally {
      process.destroyForcibly();
      Files.deleteIfExists(log);
    }
  }

  static String url(PostgreSQLContainer<?> postgres) {
    return "jdbc:postgresql://"
        + postgres.getHost()
        + ":"
        + postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)
        + "/sumak_config";
  }

  static Connection asRuntime(PostgreSQLContainer<?> postgres) throws SQLException {
    return DriverManager.getConnection(url(postgres), RUNTIME_USER, RUNTIME_PASSWORD);
  }

  static Connection asRole(
      PostgreSQLContainer<?> postgres, String database, String user, String password)
      throws SQLException {
    return DriverManager.getConnection(
        url(postgres).replace("/sumak_config", "/" + database), user, password);
  }

  static Connection asAdmin(PostgreSQLContainer<?> postgres) throws SQLException {
    return DriverManager.getConnection(
        url(postgres), postgres.getUsername(), postgres.getPassword());
  }

  static List<String> query(Statement s, String sql) throws SQLException {
    try (var result = s.executeQuery(sql)) {
      var values = new ArrayList<String>();
      while (result.next()) {
        values.add(result.getString(1));
      }
      return values;
    }
  }

  static void assertRejected(Statement s, String sql, String sqlState, String detail) {
    assertThatThrownBy(() -> s.execute(sql))
        .as(sql)
        .isInstanceOfSatisfying(
            SQLException.class,
            failure -> {
              assertThat(failure.getSQLState()).isEqualTo(sqlState);
              assertThat(failure.getMessage()).contains(detail);
            });
  }
}
