package ec.gob.sumak.config.persistence;

import static ec.gob.sumak.config.persistence.ConfigDatabase.assertRejected;
import static ec.gob.sumak.config.persistence.ConfigDatabase.query;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.ConfigServiceApplication;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Integration gate: profile behaviour and role isolation of the owning sumak_config database. */
@Testcontainers
class ConfigDatabaseRolesIT {

  private static final String INSUFFICIENT_PRIVILEGE = "42501";
  private static final String PUBLIC_RELATIONS =
      "SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
          + "WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p', 'v', 'm', 'S')";

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static List<String> relationsAfterRuntimeStartOnEmptyDatabase;

  @BeforeAll
  static void startRuntimeOnEmptyDatabaseThenMigrate() throws Exception {
    ConfigDatabase.bootstrapRoles(POSTGRES);
    try (var application = startRuntime();
        Connection c = ConfigDatabase.asAdmin(POSTGRES);
        Statement s = c.createStatement()) {
      assertThat(application.getBeansOfType(Flyway.class)).isEmpty();
      relationsAfterRuntimeStartOnEmptyDatabase = query(s, PUBLIC_RELATIONS);
    }
    ConfigDatabase.migrate(POSTGRES);
  }

  @Test
  void defaultProfileDoesNotMigrate() {
    assertThat(relationsAfterRuntimeStartOnEmptyDatabase).isEmpty();
  }

  @Test
  void migrationProfileCreatesTablesOwnedByTheOwnerRole() throws SQLException {
    try (Connection c = ConfigDatabase.asAdmin(POSTGRES);
        Statement s = c.createStatement()) {
      assertThat(
              query(
                  s,
                  "SELECT tablename || '|' || tableowner FROM pg_tables "
                      + "WHERE schemaname = 'public'"))
          .containsExactlyInAnyOrder(
              "configuration_parameter|config_owner",
              "configuration_revision|config_owner",
              "policy_rule_version|config_owner",
              "outbox_event|config_owner",
              "inbox_event|config_owner",
              "idempotency_record|config_owner",
              "flyway_schema_history|config_owner");
      assertThat(
              query(
                  s,
                  "SELECT concat_ws('|', version, installed_by, success) "
                      + "FROM flyway_schema_history WHERE version IS NOT NULL"))
          // installed_by is current_user, so it shows the SET ROLE of the migration session
          .containsExactlyInAnyOrder("1|config_owner|t", "2|config_owner|t");
    }
  }

  @Test
  void repeatedMigrationAppliesNothing() throws Exception {
    try (Connection c = ConfigDatabase.asAdmin(POSTGRES);
        Statement s = c.createStatement()) {
      String history = "SELECT to_jsonb(h)::text FROM flyway_schema_history h ORDER BY 1";
      var before = query(s, history);
      ConfigDatabase.migrate(POSTGRES);
      assertThat(query(s, history)).isEqualTo(before);
    }
  }

  @Test
  void runtimeApplicationIsReadyOnMigratedDatabase() throws IOException, InterruptedException {
    try (var application = startRuntime();
        var client = HttpClient.newHttpClient()) {
      assertThat(application.getBeansOfType(Flyway.class)).isEmpty();
      String port = application.getEnvironment().getProperty("local.server.port");
      var response =
          client.send(
              HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/health/readiness"))
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.body()).contains("\"status\":\"UP\"");
    }
  }

  @Test
  void runtimeCanReadAndWriteEveryTable() throws SQLException {
    UUID parameter = UUID.randomUUID();
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      String[] inserts = {
        "configuration_parameter (id, key, description, value_type) VALUES ('"
            + parameter
            + "', 'synthetic.dml', 'synthetic', 'INTEGER')",
        "configuration_revision (id, parameter_id, version, value, effective_from) VALUES "
            + "(gen_random_uuid(), '"
            + parameter
            + "', 1, '18', now())",
        "policy_rule_version (id, rule_code, version, source_ref, effective_from, parameters) "
            + "VALUES (gen_random_uuid(), 'SYNTHETIC', 1, 'synthetic', current_date, '{}')",
        "outbox_event (event_id, aggregate_type, aggregate_ref, aggregate_version, event_type, "
            + "schema_version, destination, payload, occurred_at) VALUES (gen_random_uuid(), "
            + "'synthetic', gen_random_uuid(), 1, 'Synthetic', 1, 'KAFKA', '{}', now())",
        "inbox_event (producer, event_id, schema_version, payload_digest, received_at) VALUES "
            + "('synthetic', gen_random_uuid(), 1, repeat('a', 64), now())",
        "idempotency_record (scope_key, operation, command_id, request_digest) VALUES "
            + "('synthetic', 'synthetic', gen_random_uuid(), repeat('a', 64))"
      };
      // children first so that the parameter can be deleted last
      for (String insert : inserts) {
        assertThat(s.executeUpdate("INSERT INTO " + insert)).isEqualTo(1);
      }
      String[][] mutable = {
        {"configuration_revision", "state"},
        {"policy_rule_version", "state"},
        {"outbox_event", "state"},
        {"inbox_event", "status"},
        {"idempotency_record", "status"},
        {"configuration_parameter", "description"}
      };
      for (String[] table : mutable) {
        assertThat(query(s, "SELECT count(*) FROM " + table[0])).containsExactly("1");
        assertThat(s.executeUpdate("UPDATE " + table[0] + " SET " + table[1] + " = " + table[1]))
            .isEqualTo(1);
        assertThat(s.executeUpdate("DELETE FROM " + table[0])).isEqualTo(1);
      }
    }
  }

  @Test
  void runtimeCannotRunDdlOrAssumeTheOwnerRole() throws SQLException {
    String[] statements = {
      "CREATE TABLE intruder (id integer)",
      "CREATE TEMPORARY TABLE intruder (id integer)",
      "CREATE SCHEMA intruder",
      "CREATE INDEX intruder ON configuration_parameter (description)",
      "ALTER TABLE configuration_parameter ADD COLUMN intruder integer",
      "ALTER TABLE configuration_revision "
          + "DROP CONSTRAINT ex_configuration_revision_published_overlap",
      "DROP TABLE idempotency_record",
      "DROP INDEX ix_outbox_event_dispatch",
      "TRUNCATE outbox_event",
      "ALTER TABLE flyway_schema_history OWNER TO config_runtime",
      "SET ROLE config_owner"
    };
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      for (String statement : statements) {
        // only the SQLSTATE is stable across ownership, schema and role denials
        assertRejected(s, statement, INSUFFICIENT_PRIVILEGE, "ERROR");
      }
    }
  }

  @Test
  void configRolesCannotConnectToAnotherOwnersDatabase() throws SQLException {
    // positive control: the other database exists and accepts its own runtime role
    try (Connection c =
        ConfigDatabase.asRole(
            POSTGRES, "sumak_identity", "identity_runtime", "synthetic-identity-runtime")) {
      assertThat(c.isValid(5)).isTrue();
    }
    String[][] roles = {
      {ConfigDatabase.RUNTIME_USER, ConfigDatabase.RUNTIME_PASSWORD},
      {ConfigDatabase.MIGRATION_USER, ConfigDatabase.MIGRATION_PASSWORD}
    };
    for (String[] role : roles) {
      assertThatThrownBy(
              () -> ConfigDatabase.asRole(POSTGRES, "sumak_identity", role[0], role[1]).close())
          .as(role[0])
          .isInstanceOfSatisfying(
              SQLException.class,
              failure -> assertThat(failure.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
    }
  }

  private static ConfigurableApplicationContext startRuntime() {
    return new SpringApplicationBuilder(ConfigServiceApplication.class)
        .run(
            "--server.port=0",
            "--CONFIG_DB_URL=" + ConfigDatabase.url(POSTGRES),
            "--CONFIG_DB_USERNAME=" + ConfigDatabase.RUNTIME_USER,
            "--CONFIG_DB_PASSWORD=" + ConfigDatabase.RUNTIME_PASSWORD);
  }
}
