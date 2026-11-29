package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: role isolation of the owning sumak_identity database, prepared with the real
 * DEV role bootstrap. The runtime role changes data only and reaches no other owner's database.
 */
@Testcontainers
class IdentityDatabaseRolesIT {

  private static final String INSUFFICIENT_PRIVILEGE = "42501";

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  private static IdentityDatabase database;

  @BeforeAll
  static void migrate() throws Exception {
    database = IdentityDatabase.prepare(POSTGRES);
  }

  @Test
  void runtimeCannotRunDdlOrAssumeTheOwnerRole() throws SQLException {
    String[] statements = {
      "CREATE TABLE intruder (id integer)",
      "CREATE TEMPORARY TABLE intruder (id integer)",
      "CREATE SCHEMA intruder",
      "CREATE INDEX intruder ON identity_account (status)",
      "ALTER TABLE identity_account ADD COLUMN intruder integer",
      "ALTER TABLE identity_account DROP CONSTRAINT uq_identity_account_issuer_subject",
      "DROP TABLE idempotency_record",
      "DROP INDEX ix_outbox_event_dispatch",
      "TRUNCATE outbox_event",
      "ALTER TABLE flyway_schema_history OWNER TO identity_runtime",
      "SET ROLE identity_owner"
    };
    try (Connection c = database.asRuntime();
        Statement s = c.createStatement()) {
      for (String statement : statements) {
        assertDenied(statement, () -> s.execute(statement));
      }
    }
  }

  @Test
  void identityRolesCannotConnectToAnotherOwnersDatabase() throws SQLException {
    // positive control: the other database exists and accepts its own runtime role
    try (Connection c = database.asConfigRuntime("sumak_config")) {
      assertThat(c.isValid(5)).isTrue();
    }
    assertDenied("identity_runtime", () -> database.asRuntime("sumak_config").close());
    assertDenied("identity_migration", () -> database.asMigration("sumak_config").close());
  }

  @Test
  void anotherOwnersRuntimeCannotConnectToIdentity() {
    assertDenied("config_runtime", () -> database.asConfigRuntime("sumak_identity").close());
  }

  private static void assertDenied(String description, ThrowingCallable action) {
    assertThatThrownBy(action)
        .as(description)
        .isInstanceOfSatisfying(
            SQLException.class,
            failure -> assertThat(failure.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
  }
}
