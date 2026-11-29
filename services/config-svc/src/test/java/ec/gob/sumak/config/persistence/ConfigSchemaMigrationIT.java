package ec.gob.sumak.config.persistence;

import static ec.gob.sumak.config.persistence.ConfigDatabase.assertRejected;
import static ec.gob.sumak.config.persistence.ConfigDatabase.query;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Integration gate: the migrated schema matches the CFG data dictionary and its invariants hold on
 * real PostgreSQL. Constraints are exercised with the runtime role; synthetic data only.
 */
@Testcontainers
class ConfigSchemaMigrationIT {

  private static final String STRING_TOO_LONG = "22001";
  private static final String NOT_NULL_VIOLATION = "23502";
  private static final String FOREIGN_KEY_VIOLATION = "23503";
  private static final String UNIQUE_VIOLATION = "23505";
  private static final String CHECK_VIOLATION = "23514";
  private static final String EXCLUSION_VIOLATION = "23P01";
  private static final String OVERLAP = "ex_configuration_revision_published_overlap";

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  @BeforeAll
  static void migrateEmptyDatabase() throws Exception {
    ConfigDatabase.bootstrapRoles(POSTGRES);
    ConfigDatabase.migrate(POSTGRES);
  }

  @Test
  void columnsMatchTheDataDictionary() throws SQLException {
    // name type nullability[=default]
    Map<String, List<String>> expected =
        Map.of(
            "configuration_parameter",
            List.of(
                "id|uuid|NN",
                "key|character varying(100)|NN",
                "description|character varying(500)|NN",
                "value_type|character varying(24)|NN",
                "enabled|boolean|NN|true",
                "created_at|timestamp with time zone|NN|now()",
                "updated_at|timestamp with time zone|NN|now()",
                "row_version|bigint|NN|1"),
            "configuration_revision",
            List.of(
                "id|uuid|NN",
                "parameter_id|uuid|NN",
                "version|integer|NN",
                "value|jsonb|NN",
                "effective_from|timestamp with time zone|NN",
                "effective_until|timestamp with time zone|NULL",
                "state|character varying(16)|NN|'DRAFT'::character varying",
                "approved_by_ref|uuid|NULL",
                "approved_at|timestamp with time zone|NULL",
                "created_at|timestamp with time zone|NN|now()",
                "updated_at|timestamp with time zone|NN|now()",
                "row_version|bigint|NN|1"),
            "policy_rule_version",
            List.of(
                "id|uuid|NN",
                "rule_code|character varying(80)|NN",
                "version|integer|NN",
                "source_ref|character varying(500)|NN",
                "effective_from|date|NN",
                "effective_until|date|NULL",
                "parameters|jsonb|NN",
                "state|character varying(16)|NN|'DRAFT'::character varying",
                "approved_by_ref|uuid|NULL",
                "approved_at|timestamp with time zone|NULL",
                "created_at|timestamp with time zone|NN|now()",
                "updated_at|timestamp with time zone|NN|now()",
                "row_version|bigint|NN|1"),
            "outbox_event",
            List.of(
                "event_id|uuid|NN",
                "aggregate_type|character varying(60)|NN",
                "aggregate_ref|uuid|NN",
                "aggregate_version|bigint|NN",
                "event_type|character varying(100)|NN",
                "schema_version|integer|NN",
                "destination|character varying(16)|NN",
                "payload|jsonb|NN",
                "occurred_at|timestamp with time zone|NN",
                "state|character varying(16)|NN|'PENDING'::character varying",
                "attempts|integer|NN|0",
                "next_attempt_at|timestamp with time zone|NULL",
                "lease_until|timestamp with time zone|NULL",
                "published_at|timestamp with time zone|NULL"),
            "inbox_event",
            List.of(
                "producer|character varying(80)|NN",
                "event_id|uuid|NN",
                "schema_version|integer|NN",
                "payload_digest|character(64)|NN",
                "received_at|timestamp with time zone|NN",
                "processed_at|timestamp with time zone|NULL",
                "status|character varying(16)|NN|'RECEIVED'::character varying"),
            "idempotency_record",
            List.of(
                "scope_key|character varying(160)|NN",
                "operation|character varying(80)|NN",
                "command_id|uuid|NN",
                "request_digest|character(64)|NN",
                "resource_ref|uuid|NULL",
                "status|character varying(16)|NN|'PENDING'::character varying",
                "created_at|timestamp with time zone|NN|now()",
                "expires_at|timestamp with time zone|NULL",
                "terminal_reason_code|character varying(120)|NULL"));
    try (Connection c = ConfigDatabase.asAdmin(POSTGRES);
        Statement s = c.createStatement()) {
      for (var table : expected.entrySet()) {
        assertThat(
                query(
                    s,
                    "SELECT concat_ws('|', a.attname, format_type(a.atttypid, a.atttypmod), "
                        + "CASE WHEN a.attnotnull THEN 'NN' ELSE 'NULL' END, "
                        + "pg_get_expr(d.adbin, d.adrelid)) FROM pg_attribute a "
                        + "LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid "
                        + "AND d.adnum = a.attnum WHERE a.attrelid = 'public."
                        + table.getKey()
                        + "'::regclass AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attnum"))
            .as(table.getKey())
            .containsExactlyElementsOf(table.getValue());
      }
    }
  }

  @Test
  void keysAndConstraintsMatchTheDataDictionary() throws SQLException {
    String from =
        "FROM pg_constraint WHERE connamespace = 'public'::regnamespace "
            + "AND conrelid <> 'public.flyway_schema_history'::regclass ";
    try (Connection c = ConfigDatabase.asAdmin(POSTGRES);
        Statement s = c.createStatement()) {
      assertThat(
              query(
                  s,
                  "SELECT conrelid::regclass || '|' || pg_get_constraintdef(oid) "
                      + from
                      + "AND contype IN ('p', 'u', 'f')"))
          .containsExactlyInAnyOrder(
              "configuration_parameter|PRIMARY KEY (id)",
              "configuration_parameter|UNIQUE (key)",
              "configuration_revision|PRIMARY KEY (id)",
              "configuration_revision|UNIQUE (parameter_id, version)",
              "configuration_revision|FOREIGN KEY (parameter_id) "
                  + "REFERENCES configuration_parameter(id)",
              "policy_rule_version|PRIMARY KEY (id)",
              "policy_rule_version|UNIQUE (rule_code, version)",
              "outbox_event|PRIMARY KEY (event_id)",
              "outbox_event|UNIQUE (aggregate_type, aggregate_ref, aggregate_version, "
                  + "event_type, destination)",
              "inbox_event|PRIMARY KEY (producer, event_id)",
              "idempotency_record|PRIMARY KEY (scope_key, operation, command_id)");
      assertThat(query(s, "SELECT conname " + from + "AND contype IN ('c', 'x')"))
          .containsExactlyInAnyOrder(
              "ck_configuration_revision_version",
              "ck_configuration_revision_interval",
              "ck_configuration_revision_state",
              OVERLAP,
              "ck_policy_rule_version_dates",
              "ck_outbox_event_aggregate_version",
              "ck_outbox_event_schema_version",
              "ck_outbox_event_attempts",
              "ck_outbox_event_destination",
              "ck_inbox_event_schema_version");
    }
  }

  @Test
  void indexesMatchTheDataDictionaryWithoutDuplicates() throws SQLException {
    try (Connection c = ConfigDatabase.asAdmin(POSTGRES);
        Statement s = c.createStatement()) {
      assertThat(
              query(
                  s,
                  "SELECT tablename || '|' || regexp_replace(indexdef, '^.* USING ', '') "
                      + "FROM pg_indexes WHERE schemaname = 'public' "
                      + "AND tablename <> 'flyway_schema_history'"))
          .containsExactlyInAnyOrder(
              "configuration_parameter|btree (id)",
              "configuration_parameter|btree (key)",
              "configuration_revision|btree (id)",
              "configuration_revision|btree (parameter_id, version)",
              "configuration_revision|btree (parameter_id, effective_from DESC)",
              "configuration_revision|btree (state, effective_from)",
              "configuration_revision|gist (parameter_id, tstzrange(effective_from, "
                  + "effective_until, '[)'::text)) WHERE ((state)::text = 'PUBLISHED'::text)",
              "policy_rule_version|btree (id)",
              "policy_rule_version|btree (rule_code, version)",
              "policy_rule_version|btree (rule_code, effective_from DESC)",
              "policy_rule_version|btree (state, effective_from)",
              "outbox_event|btree (event_id)",
              "outbox_event|btree (aggregate_type, aggregate_ref, aggregate_version, "
                  + "event_type, destination)",
              "outbox_event|btree (state, next_attempt_at, occurred_at)",
              "outbox_event|btree (aggregate_type, aggregate_ref, aggregate_version)",
              "inbox_event|btree (producer, event_id)",
              "inbox_event|btree (status, received_at)",
              "idempotency_record|btree (scope_key, operation, command_id)",
              "idempotency_record|btree (expires_at)",
              "idempotency_record|btree (status, created_at)");
    }
  }

  @Test
  void parameterAndRevisionConstraintsRejectInvalidRows() throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      UUID parameter = insertParameter(s, "synthetic.constraints");
      assertRejected(
          s,
          parameterSql(UUID.randomUUID(), "synthetic.constraints"),
          UNIQUE_VIOLATION,
          "uq_configuration_parameter_key");
      assertRejected(
          s,
          parameterSql(UUID.randomUUID(), "k".repeat(101)),
          STRING_TOO_LONG,
          "character varying(100)");
      assertRejected(
          s,
          revisionSql(UUID.randomUUID(), 1, "DRAFT", "2026-01-01", null),
          FOREIGN_KEY_VIOLATION,
          "fk_configuration_revision_parameter");
      s.execute(revisionSql(parameter, 1, "DRAFT", "2026-01-01", null));
      assertRejected(
          s,
          "DELETE FROM configuration_parameter WHERE id = '" + parameter + "'",
          FOREIGN_KEY_VIOLATION,
          "fk_configuration_revision_parameter");
      assertRejected(
          s,
          revisionSql(parameter, 1, "DRAFT", "2027-01-01", null),
          UNIQUE_VIOLATION,
          "uq_configuration_revision_version");
      for (int version : new int[] {0, -1}) {
        assertRejected(
            s,
            revisionSql(parameter, version, "DRAFT", "2026-01-01", null),
            CHECK_VIOLATION,
            "ck_configuration_revision_version");
      }
      for (String until : new String[] {"2026-01-01", "2025-12-31"}) {
        assertRejected(
            s,
            revisionSql(parameter, 2, "DRAFT", "2026-01-01", until),
            CHECK_VIOLATION,
            "ck_configuration_revision_interval");
      }
      assertRejected(
          s,
          revisionSql(parameter, 2, "APPROVED", "2026-01-01", null),
          CHECK_VIOLATION,
          "ck_configuration_revision_state");
      assertRejected(
          s,
          "UPDATE configuration_revision SET value = NULL WHERE parameter_id = '" + parameter + "'",
          NOT_NULL_VIOLATION,
          "value");
    }
  }

  @Test
  void policyOutboxInboxAndIdempotencyConstraintsHold() throws SQLException {
    UUID aggregate = UUID.randomUUID();
    UUID event = UUID.randomUUID();
    UUID command = UUID.randomUUID();
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      s.execute(policySql(1, "2026-01-01", null));
      assertRejected(
          s, policySql(1, "2027-01-01", null), UNIQUE_VIOLATION, "uq_policy_rule_version");
      s.execute(policySql(2, "2026-01-01", "2026-01-01"));
      assertRejected(
          s,
          policySql(3, "2026-01-01", "2025-12-31"),
          CHECK_VIOLATION,
          "ck_policy_rule_version_dates");

      s.execute(outboxSql(aggregate, 1, 1, "KAFKA", 0));
      assertRejected(
          s,
          outboxSql(aggregate, 1, 1, "KAFKA", 0),
          UNIQUE_VIOLATION,
          "uq_outbox_event_aggregate_delivery");
      s.execute(outboxSql(aggregate, 1, 1, "RABBIT", 0));
      assertRejected(
          s,
          outboxSql(aggregate, 0, 1, "KAFKA", 0),
          CHECK_VIOLATION,
          "ck_outbox_event_aggregate_version");
      assertRejected(
          s,
          outboxSql(aggregate, 2, 0, "KAFKA", 0),
          CHECK_VIOLATION,
          "ck_outbox_event_schema_version");
      assertRejected(
          s, outboxSql(aggregate, 2, 1, "KAFKA", -1), CHECK_VIOLATION, "ck_outbox_event_attempts");
      assertRejected(
          s, outboxSql(aggregate, 2, 1, "SQS", 0), CHECK_VIOLATION, "ck_outbox_event_destination");

      s.execute(inboxSql("producer-a", event, 1));
      assertRejected(s, inboxSql("producer-a", event, 1), UNIQUE_VIOLATION, "inbox_event_pkey");
      s.execute(inboxSql("producer-b", event, 1));
      assertRejected(
          s, inboxSql("producer-c", event, 0), CHECK_VIOLATION, "ck_inbox_event_schema_version");

      s.execute(idempotencySql("operation-a", command));
      assertRejected(
          s, idempotencySql("operation-a", command), UNIQUE_VIOLATION, "idempotency_record_pkey");
      s.execute(idempotencySql("operation-b", command));
    }
  }

  @Test
  void overlappingPublishedIntervalsAreRejected() throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      UUID bounded = insertParameter(s, "synthetic.overlap.bounded");
      s.execute(revisionSql(bounded, 1, "PUBLISHED", "2026-02-01", "2026-03-01"));
      String[][] overlapping = {
        {"2026-02-01", "2026-03-01"},
        {"2026-01-15", "2026-02-02"},
        {"2026-02-28", "2026-04-01"},
        {"2026-02-10", "2026-02-20"},
        {"2026-01-01", "2026-04-01"},
        {"2026-02-15", null},
        {"2026-01-01", null}
      };
      for (String[] interval : overlapping) {
        assertRejected(
            s,
            revisionSql(bounded, 2, "PUBLISHED", interval[0], interval[1]),
            EXCLUSION_VIOLATION,
            OVERLAP);
      }

      UUID open = insertParameter(s, "synthetic.overlap.open");
      s.execute(revisionSql(open, 1, "PUBLISHED", "2026-02-01", null));
      for (String[] interval :
          new String[][] {
            {"2027-01-01", "2027-02-01"}, {"2027-01-01", null}, {"2026-01-01", "2026-02-02"}
          }) {
        assertRejected(
            s,
            revisionSql(open, 2, "PUBLISHED", interval[0], interval[1]),
            EXCLUSION_VIOLATION,
            OVERLAP);
      }
    }
  }

  @Test
  void adjacentNonPublishedAndOtherParameterIntervalsAreAllowed() throws SQLException {
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      UUID first = insertParameter(s, "synthetic.allowed.first");
      UUID second = insertParameter(s, "synthetic.allowed.second");
      s.execute(revisionSql(first, 1, "PUBLISHED", "2026-02-01", "2026-03-01"));
      s.execute(revisionSql(first, 2, "PUBLISHED", "2026-01-01", "2026-02-01"));
      s.execute(revisionSql(first, 3, "PUBLISHED", "2026-03-01", null));
      s.execute(revisionSql(first, 4, "DRAFT", "2026-02-01", null));
      s.execute(revisionSql(first, 5, "DRAFT", "2026-02-01", null));
      s.execute(revisionSql(first, 6, "SUPERSEDED", "2026-02-01", "2026-03-01"));
      s.execute(revisionSql(second, 1, "PUBLISHED", "2026-01-01", null));

      // publishing an existing draft is subject to the same rule
      String publish =
          "UPDATE configuration_revision SET state = 'PUBLISHED' WHERE version = 4 "
              + "AND parameter_id = '"
              + first
              + "'";
      assertRejected(s, publish, EXCLUSION_VIOLATION, OVERLAP);
      // superseding the current revisions frees their intervals
      s.execute(
          "UPDATE configuration_revision SET state = 'SUPERSEDED' WHERE version IN (1, 3) "
              + "AND parameter_id = '"
              + first
              + "'");
      assertThat(s.executeUpdate(publish)).isEqualTo(1);
    }
  }

  @Test
  void concurrentPublicationLeavesOnlyOnePublishedRevision() throws Exception {
    UUID parameter;
    try (Connection c = ConfigDatabase.asRuntime(POSTGRES);
        Statement s = c.createStatement()) {
      parameter = insertParameter(s, "synthetic.concurrent");
      s.execute(revisionSql(parameter, 1, "DRAFT", "2026-01-01", null));
      s.execute(revisionSql(parameter, 2, "DRAFT", "2026-06-01", null));
    }
    String publish =
        "UPDATE configuration_revision SET state = 'PUBLISHED' WHERE parameter_id = '"
            + parameter
            + "' AND version = ";
    try (var executor = Executors.newSingleThreadExecutor();
        Connection winner = ConfigDatabase.asRuntime(POSTGRES);
        Connection loser = ConfigDatabase.asRuntime(POSTGRES);
        Connection observer = ConfigDatabase.asAdmin(POSTGRES);
        Statement first = winner.createStatement();
        Statement second = loser.createStatement();
        Statement watch = observer.createStatement()) {
      winner.setAutoCommit(false);
      loser.setAutoCommit(false);
      second.setQueryTimeout(30);
      String loserPid = query(second, "SELECT pg_backend_pid()").getFirst();
      assertThat(first.executeUpdate(publish + 1)).isEqualTo(1);

      var blocked =
          executor.submit(
              () -> {
                assertRejected(second, publish + 2, EXCLUSION_VIOLATION, OVERLAP);
                loser.rollback();
                return null;
              });
      // commit only once the second transaction is really waiting on the first one
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
      while (!query(watch, "SELECT wait_event_type FROM pg_stat_activity WHERE pid = " + loserPid)
          .contains("Lock")) {
        assertThat(System.nanoTime()).as("second publication blocks").isLessThan(deadline);
        Thread.onSpinWait();
      }
      winner.commit();
      blocked.get(30, TimeUnit.SECONDS);

      assertThat(
              query(
                  watch,
                  "SELECT version || '|' || state FROM configuration_revision "
                      + "WHERE parameter_id = '"
                      + parameter
                      + "' ORDER BY version"))
          .containsExactly("1|PUBLISHED", "2|DRAFT");
    }
  }

  private static String parameterSql(UUID id, String key) {
    return "INSERT INTO configuration_parameter (id, key, description, value_type) VALUES ('"
        + id
        + "', '"
        + key
        + "', 'synthetic', 'INTEGER')";
  }

  private static UUID insertParameter(Statement s, String key) throws SQLException {
    UUID id = UUID.randomUUID();
    s.execute(parameterSql(id, key));
    return id;
  }

  private static String revisionSql(
      UUID parameter, int version, String state, String from, String until) {
    return "INSERT INTO configuration_revision (id, parameter_id, version, value, state, "
        + "effective_from, effective_until) VALUES (gen_random_uuid(), '"
        + parameter
        + "', "
        + version
        + ", '18', '"
        + state
        + "', "
        + instant(from)
        + ", "
        + instant(until)
        + ")";
  }

  private static String instant(String date) {
    return date == null ? "NULL" : "'" + date + "T00:00:00Z'";
  }

  private static String policySql(int version, String from, String until) {
    return "INSERT INTO policy_rule_version (id, rule_code, version, source_ref, parameters, "
        + "effective_from, effective_until) VALUES (gen_random_uuid(), 'SYNTHETIC_RULE', "
        + version
        + ", 'synthetic-source', '{}', '"
        + from
        + "', "
        + (until == null ? "NULL" : "'" + until + "'")
        + ")";
  }

  private static String outboxSql(
      UUID aggregate, long version, int schemaVersion, String destination, int attempts) {
    return "INSERT INTO outbox_event (event_id, aggregate_type, aggregate_ref, aggregate_version, "
        + "event_type, schema_version, destination, payload, occurred_at, attempts) VALUES "
        + "(gen_random_uuid(), 'configuration_parameter', '"
        + aggregate
        + "', "
        + version
        + ", 'SyntheticEvent', "
        + schemaVersion
        + ", '"
        + destination
        + "', '{}', now(), "
        + attempts
        + ")";
  }

  private static String inboxSql(String producer, UUID event, int schemaVersion) {
    return "INSERT INTO inbox_event (producer, event_id, schema_version, payload_digest, "
        + "received_at) VALUES ('"
        + producer
        + "', '"
        + event
        + "', "
        + schemaVersion
        + ", repeat('a', 64), now())";
  }

  private static String idempotencySql(String operation, UUID command) {
    return "INSERT INTO idempotency_record (scope_key, operation, command_id, request_digest) "
        + "VALUES ('synthetic', '"
        + operation
        + "', '"
        + command
        + "', repeat('a', 64))";
  }
}
