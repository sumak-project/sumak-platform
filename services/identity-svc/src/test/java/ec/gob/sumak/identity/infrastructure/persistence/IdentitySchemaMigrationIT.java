package ec.gob.sumak.identity.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate (requires Docker + a PostgreSQL image at runtime). Validates Flyway clean and
 * V2-to-V3 upgrade paths of the owning identity database and key invariants on real PostgreSQL. The
 * upgrade test owns a separate database, so test order does not matter. No cross-owner SQL; no real
 * personal data; synthetic data only.
 */
@Testcontainers
class IdentitySchemaMigrationIT {

  private static final String STRING_TOO_LONG = "22001";
  private static final String NOT_NULL_VIOLATION = "23502";
  private static final String UNIQUE_VIOLATION = "23505";
  private static final String CHECK_VIOLATION = "23514";

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  @BeforeAll
  static void migrateEmptyDatabase() {
    var result = flyway(POSTGRES.getJdbcUrl(), null).migrate();
    assertThat(result.success).isTrue();
    assertThat(result.migrationsExecuted).isEqualTo(3);
  }

  @Test
  void createsAllOwnedTables() throws SQLException {
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      for (String table :
          new String[] {
            "identity_account", "identity_person_link", "institutional_role", "role_assignment",
            "identity_security_event", "outbox_event", "inbox_event", "idempotency_record"
          }) {
        assertThat(query(s, "SELECT to_regclass('public." + table + "') IS NOT NULL"))
            .as("table %s exists", table)
            .containsExactly("t");
      }
    }
  }

  @Test
  void seedsAllInstitutionalRoles() throws SQLException {
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      assertThat(query(s, "SELECT count(*) FROM institutional_role")).containsExactly("5");
    }
  }

  @Test
  void createsV3Indexes() throws SQLException {
    String[][] expected = {
      {"ix_identity_account_status_updated_at", "identity_account", "(status, updated_at DESC)"},
      {
        "ix_role_assignment_account_role_revoked",
        "role_assignment",
        "(account_id, role_code, revoked_at)"
      },
      {"ix_role_assignment_scope", "role_assignment", "(scope_type, scope_ref)"},
      {
        "ix_identity_security_event_account_occurred",
        "identity_security_event",
        "(account_id, occurred_at DESC)"
      },
      {
        "ix_identity_security_event_kind_occurred",
        "identity_security_event",
        "(kind, occurred_at DESC)"
      },
      {
        "uq_outbox_event_aggregate_delivery",
        "outbox_event",
        "(aggregate_type, aggregate_ref, aggregate_version, event_type, destination)"
      },
      {"ix_outbox_event_dispatch", "outbox_event", "(state, next_attempt_at, occurred_at)"},
      {
        "ix_outbox_event_aggregate",
        "outbox_event",
        "(aggregate_type, aggregate_ref, aggregate_version)"
      },
      {"inbox_event_pkey", "inbox_event", "(producer, event_id)"},
      {"ix_inbox_event_status_received_at", "inbox_event", "(status, received_at)"}
    };
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      for (String[] index : expected) {
        assertThat(
                query(
                    s,
                    "SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' AND indexname = '"
                        + index[0]
                        + "' AND tablename = '"
                        + index[1]
                        + "'"))
            .as("index %s", index[0])
            .singleElement()
            .asString()
            .endsWith(index[2]);
      }
    }
  }

  @Test
  void uniqueIssuerSubjectIsEnforced() throws SQLException {
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      insertAccount(s, UUID.randomUUID(), "issuer-x", "synthetic-subject");
      assertRejected(
          s,
          accountSql(UUID.randomUUID(), "issuer-x", "synthetic-subject"),
          UNIQUE_VIOLATION,
          "uq_identity_account_issuer_subject");
      // same subject under a different issuer is allowed (issuer isolation)
      insertAccount(s, UUID.randomUUID(), "issuer-y", "synthetic-subject");
    }
  }

  @Test
  void invalidStatusAndChannelRejected() throws SQLException {
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      assertRejected(
          s,
          "INSERT INTO identity_account (id, issuer, subject, channel, status) VALUES ('"
              + UUID.randomUUID()
              + "', 'i', 's1', 'STAFF', 'NOT_VALID')",
          CHECK_VIOLATION,
          "identity_account_status_check");
      assertRejected(
          s,
          "INSERT INTO identity_account (id, issuer, subject, channel, status) VALUES ('"
              + UUID.randomUUID()
              + "', 'i', 's2', 'NOT_VALID', 'PENDING')",
          CHECK_VIOLATION,
          "identity_account_channel_check");
    }
  }

  @Test
  void overLengthValuesRejected() throws SQLException {
    UUID account = UUID.randomUUID();
    UUID assignment = UUID.randomUUID();
    UUID securityEvent = UUID.randomUUID();
    UUID outbox = UUID.randomUUID();
    UUID inbox = UUID.randomUUID();
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      insertAccount(s, account, "issuer-length", "subject-length");
      s.execute(
          "INSERT INTO identity_person_link (account_id, staff_directory_ref, proof_ref, verified_at, method) "
              + "VALUES ('"
              + account
              + "', 'staff-length', 'proof', now(), 'SYNTHETIC')");
      s.execute(assignmentSql(assignment, account, "scope-length", "now()", "NULL"));
      s.execute(
          "INSERT INTO identity_security_event (id, account_id, kind, outcome, occurred_at, reason_code) "
              + "VALUES ('"
              + securityEvent
              + "', '"
              + account
              + "', 'SYNTHETIC', 'OK', now(), 'NONE')");
      s.execute(outboxSql(outbox, UUID.randomUUID(), "KAFKA", 0));
      s.execute(inboxSql(inbox, "producer-length", "a".repeat(64)));

      Object[][] limits = {
        {"identity_account", "id", account, "issuer", 255},
        {"identity_account", "id", account, "subject", 255},
        {"identity_account", "id", account, "channel", 16},
        {"identity_account", "id", account, "status", 20},
        {"identity_person_link", "account_id", account, "staff_directory_ref", 255},
        {"identity_person_link", "account_id", account, "proof_ref", 160},
        {"identity_person_link", "account_id", account, "method", 32},
        {"institutional_role", "code", "CITIZEN", "code", 48},
        {"institutional_role", "code", "CITIZEN", "display_name", 100},
        {"role_assignment", "id", assignment, "role_code", 48},
        {"role_assignment", "id", assignment, "scope_type", 24},
        {"role_assignment", "id", assignment, "scope_ref", 120},
        {"identity_security_event", "id", securityEvent, "kind", 40},
        {"identity_security_event", "id", securityEvent, "outcome", 16},
        {"identity_security_event", "id", securityEvent, "reason_code", 48},
        {"outbox_event", "id", outbox, "event_type", 100},
        {"outbox_event", "id", outbox, "aggregate_type", 60},
        {"outbox_event", "id", outbox, "destination", 16},
        {"outbox_event", "id", outbox, "state", 16},
        {"inbox_event", "event_id", inbox, "producer", 80},
        {"inbox_event", "event_id", inbox, "status", 16}
      };
      for (Object[] limit : limits) {
        assertThat(
                query(
                    s,
                    "SELECT character_maximum_length FROM information_schema.columns "
                        + "WHERE table_schema = 'public' AND table_name = '"
                        + limit[0]
                        + "' AND column_name = '"
                        + limit[3]
                        + "'"))
            .as("%s.%s length", limit[0], limit[3])
            .containsExactly(String.valueOf(limit[4]));
        assertRejected(
            s,
            "UPDATE "
                + limit[0]
                + " SET "
                + limit[3]
                + " = '"
                + "x".repeat((int) limit[4] + 1)
                + "' WHERE "
                + limit[1]
                + " = '"
                + limit[2]
                + "'",
            STRING_TOO_LONG,
            "character varying(" + limit[4] + ")");
      }
    }
  }

  @Test
  void invalidOutboxRowsRejected() throws SQLException {
    UUID aggregate = UUID.randomUUID();
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      s.execute(outboxSql(UUID.randomUUID(), aggregate, "KAFKA", 0));
      assertRejected(
          s,
          outboxSql(UUID.randomUUID(), aggregate, "KAFKA", 0),
          UNIQUE_VIOLATION,
          "uq_outbox_event_aggregate_delivery");
      // the same fact routed to the other destination is a distinct delivery
      s.execute(outboxSql(UUID.randomUUID(), aggregate, "RABBIT", 0));
      assertRejected(
          s,
          outboxSql(UUID.randomUUID(), UUID.randomUUID(), "SQS", 0),
          CHECK_VIOLATION,
          "ck_outbox_event_destination");
      assertRejected(
          s,
          outboxSql(UUID.randomUUID(), UUID.randomUUID(), "KAFKA", -1),
          CHECK_VIOLATION,
          "ck_outbox_event_attempts");
      assertRejected(
          s,
          "INSERT INTO outbox_event (id, event_type, schema_version, aggregate_ref, "
              + "aggregate_version, occurred_at, payload, aggregate_type, destination) VALUES ('"
              + UUID.randomUUID()
              + "', 'X', 0, '"
              + UUID.randomUUID()
              + "', 0, now(), '{}'::jsonb, 'identity_account', 'KAFKA')",
          CHECK_VIOLATION,
          "outbox_event_schema_version_check");
      for (String missing : new String[] {"aggregate_type", "destination"}) {
        assertRejected(
            s,
            "UPDATE outbox_event SET "
                + missing
                + " = NULL WHERE aggregate_ref = '"
                + aggregate
                + "'",
            NOT_NULL_VIOLATION,
            missing);
      }
    }
  }

  @Test
  void inboxIsDeduplicatedPerProducerAndRequiresValidDigest() throws SQLException {
    UUID eventId = UUID.randomUUID();
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      s.execute(inboxSql(eventId, "producer-a", "a".repeat(64)));
      assertRejected(
          s, inboxSql(eventId, "producer-a", "b".repeat(64)), UNIQUE_VIOLATION, "inbox_event_pkey");
      s.execute(inboxSql(eventId, "producer-b", "a".repeat(64)));
      assertThat(query(s, "SELECT status FROM inbox_event WHERE event_id = '" + eventId + "'"))
          .containsExactly("RECEIVED", "RECEIVED");
      for (String digest : new String[] {"a".repeat(63), "A".repeat(64), "g".repeat(64)}) {
        assertRejected(
            s,
            inboxSql(UUID.randomUUID(), "producer-a", digest),
            CHECK_VIOLATION,
            "ck_inbox_event_digest");
      }
    }
  }

  @Test
  void duplicateActiveRoleAssignmentAndInvalidPeriodRejected() throws SQLException {
    UUID account = UUID.randomUUID();
    UUID first = UUID.randomUUID();
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      insertAccount(s, account, "issuer-role", "subject-role");
      s.execute(assignmentSql(first, account, "scope-a", "now()", "NULL"));
      assertRejected(
          s,
          assignmentSql(UUID.randomUUID(), account, "scope-a", "now()", "NULL"),
          UNIQUE_VIOLATION,
          "uq_role_assignment_active");
      // once revoked, the same grant can be issued again
      s.execute("UPDATE role_assignment SET revoked_at = now() WHERE id = '" + first + "'");
      s.execute(assignmentSql(UUID.randomUUID(), account, "scope-a", "now()", "NULL"));
      for (String until : new String[] {"'2026-01-01T00:00:00Z'", "'2025-12-31T00:00:00Z'"}) {
        assertRejected(
            s,
            assignmentSql(UUID.randomUUID(), account, "scope-b", "'2026-01-01T00:00:00Z'", until),
            CHECK_VIOLATION,
            "ck_role_assignment_period");
      }
    }
  }

  @Test
  void personLinkRequiresExactlyOneOwnerReference() throws SQLException {
    UUID staff = UUID.randomUUID();
    UUID citizen = UUID.randomUUID();
    UUID invalid = UUID.randomUUID();
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      for (UUID id : new UUID[] {staff, citizen, invalid}) {
        insertAccount(s, id, "issuer-link", "subject-" + id);
      }
      s.execute(personLinkSql(staff, "NULL", "'staff-xor'"));
      s.execute(personLinkSql(citizen, "'" + UUID.randomUUID() + "'", "NULL"));
      assertRejected(
          s,
          personLinkSql(invalid, "NULL", "NULL"),
          CHECK_VIOLATION,
          "ck_identity_person_link_owner");
      assertRejected(
          s,
          personLinkSql(invalid, "'" + UUID.randomUUID() + "'", "'staff-both'"),
          CHECK_VIOLATION,
          "ck_identity_person_link_owner");
    }
  }

  @Test
  void upgradesPopulatedV2DatabasePreservingRowsAndBackfilling() throws SQLException {
    try (Connection c = connect();
        Statement s = c.createStatement()) {
      s.execute("CREATE DATABASE identity_upgrade");
    }
    String url =
        POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/identity_upgrade");
    assertThat(flyway(url, "2").migrate().migrationsExecuted).isEqualTo(2);

    UUID account = UUID.randomUUID();
    UUID published = UUID.randomUUID();
    UUID unpublished = UUID.randomUUID();
    UUID processed = UUID.randomUUID();
    UUID unprocessed = UUID.randomUUID();
    try (Connection c =
            DriverManager.getConnection(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        Statement s = c.createStatement()) {
      insertAccount(s, account, "https://issuer.example", "synthetic-upgrade");
      s.execute(assignmentSql(UUID.randomUUID(), account, "synthetic-scope", "now()", "NULL"));
      s.execute(v2OutboxSql(published, account, 0, "now()"));
      s.execute(v2OutboxSql(unpublished, account, 1, "NULL"));
      s.execute(
          "INSERT INTO inbox_event (event_id, event_type, schema_version, processed_at) VALUES ('"
              + processed
              + "', 'SyntheticEvent', 1, now()), ('"
              + unprocessed
              + "', 'SyntheticEvent', 1, NULL)");
      s.execute(
          "INSERT INTO idempotency_record (scope_key, operation, command_id, request_digest, "
              + "status, account_id, resource_ref, result) VALUES ('admin:synthetic', 'test', '"
              + UUID.randomUUID()
              + "', repeat('a', 64), 'COMPLETED', '"
              + account
              + "', '"
              + account
              + "', '{}'::jsonb)");

      var accounts = snapshot(s, "identity_account", "{}");
      var assignments = snapshot(s, "role_assignment", "{}");
      var outbox = snapshot(s, "outbox_event", "{}");
      var inbox = snapshot(s, "inbox_event", "{}");
      var receipts = snapshot(s, "idempotency_record", "{}");

      Flyway upgrade = flyway(url, null);
      var result = upgrade.migrate();
      assertThat(result.success).isTrue();
      assertThat(result.migrationsExecuted).isEqualTo(1);
      upgrade.validate();
      assertThat(upgrade.info().pending()).isEmpty();

      assertThat(snapshot(s, "identity_account", "{}")).hasSize(1).isEqualTo(accounts);
      assertThat(snapshot(s, "role_assignment", "{}")).hasSize(1).isEqualTo(assignments);
      assertThat(
              snapshot(
                  s,
                  "outbox_event",
                  "{aggregate_type,destination,state,attempts,next_attempt_at,lease_until}"))
          .hasSize(2)
          .isEqualTo(outbox);
      assertThat(snapshot(s, "inbox_event", "{producer,payload_digest,status}"))
          .hasSize(2)
          .isEqualTo(inbox);
      assertThat(snapshot(s, "idempotency_record", "{}")).hasSize(1).isEqualTo(receipts);

      String outboxBackfill =
          "SELECT concat_ws('|', aggregate_type, destination, state, attempts, "
              + "coalesce(next_attempt_at::text, 'null'), coalesce(lease_until::text, 'null')) "
              + "FROM outbox_event WHERE id = '";
      assertThat(query(s, outboxBackfill + published + "'"))
          .containsExactly("identity_account|KAFKA|PUBLISHED|0|null|null");
      assertThat(query(s, outboxBackfill + unpublished + "'"))
          .containsExactly("identity_account|KAFKA|PENDING|0|null|null");
      String inboxBackfill =
          "SELECT concat_ws('|', producer, payload_digest, status) "
              + "FROM inbox_event WHERE event_id = '";
      assertThat(query(s, inboxBackfill + processed + "'"))
          .containsExactly("legacy|" + "0".repeat(64) + "|PROCESSED");
      assertThat(query(s, inboxBackfill + unprocessed + "'"))
          .containsExactly("legacy|" + "0".repeat(64) + "|RECEIVED");
    }
  }

  private static Flyway flyway(String url, String target) {
    var configuration =
        Flyway.configure()
            .dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
            .locations("classpath:db/migration");
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  /** Rows as canonical JSON text, without the columns added by a later migration. */
  private static List<String> snapshot(Statement s, String table, String addedColumns)
      throws SQLException {
    return query(
        s,
        "SELECT (to_jsonb(t) - '"
            + addedColumns
            + "'::text[])::text FROM "
            + table
            + " t ORDER BY 1");
  }

  private static List<String> query(Statement s, String sql) throws SQLException {
    try (var result = s.executeQuery(sql)) {
      var values = new ArrayList<String>();
      while (result.next()) {
        values.add(result.getString(1));
      }
      return values;
    }
  }

  private static void assertRejected(Statement s, String sql, String sqlState, String detail) {
    assertThatThrownBy(() -> s.execute(sql))
        .as(sql)
        .isInstanceOfSatisfying(
            SQLException.class,
            failure -> {
              assertThat(failure.getSQLState()).isEqualTo(sqlState);
              assertThat(failure.getMessage()).contains(detail);
            });
  }

  private static String accountSql(UUID id, String issuer, String subject) {
    return "INSERT INTO identity_account (id, issuer, subject, channel, status) VALUES ('"
        + id
        + "', '"
        + issuer
        + "', '"
        + subject
        + "', 'STAFF', 'PENDING')";
  }

  private static void insertAccount(Statement s, UUID id, String issuer, String subject)
      throws SQLException {
    s.execute(accountSql(id, issuer, subject));
  }

  private static String assignmentSql(
      UUID id, UUID account, String scopeRef, String from, String until) {
    return "INSERT INTO role_assignment (id, account_id, role_code, scope_type, scope_ref, valid_from, "
        + "valid_until, granted_by_ref) VALUES ('"
        + id
        + "', '"
        + account
        + "', 'CITIZEN', "
        + "'municipality', '"
        + scopeRef
        + "', "
        + from
        + ", "
        + until
        + ", 'synthetic-granter')";
  }

  private static String personLinkSql(UUID account, String registryRef, String staffRef) {
    return "INSERT INTO identity_person_link (account_id, registry_ref, staff_directory_ref, proof_ref, "
        + "verified_at, method) VALUES ('"
        + account
        + "', "
        + registryRef
        + ", "
        + staffRef
        + ", 'synthetic-proof', now(), 'SYNTHETIC')";
  }

  private static String v2OutboxSql(UUID id, UUID aggregate, long version, String publishedAt) {
    return "INSERT INTO outbox_event (id, event_type, schema_version, aggregate_ref, aggregate_version, "
        + "occurred_at, payload, published_at) VALUES ('"
        + id
        + "', 'IdentityLinked', 1, '"
        + aggregate
        + "', "
        + version
        + ", now(), '{\"synthetic\":\"true\"}'::jsonb, "
        + publishedAt
        + ")";
  }

  private static String outboxSql(UUID id, UUID aggregate, String destination, int attempts) {
    return "INSERT INTO outbox_event (id, event_type, schema_version, aggregate_ref, aggregate_version, "
        + "occurred_at, payload, aggregate_type, destination, attempts) VALUES ('"
        + id
        + "', 'IdentityLinked', 1, '"
        + aggregate
        + "', 0, now(), '{}'::jsonb, 'identity_account', '"
        + destination
        + "', "
        + attempts
        + ")";
  }

  private static String inboxSql(UUID eventId, String producer, String digest) {
    return "INSERT INTO inbox_event (event_id, producer, payload_digest, schema_version) VALUES ('"
        + eventId
        + "', '"
        + producer
        + "', '"
        + digest
        + "', 1)";
  }

  private static Connection connect() throws SQLException {
    return DriverManager.getConnection(
        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
  }
}
