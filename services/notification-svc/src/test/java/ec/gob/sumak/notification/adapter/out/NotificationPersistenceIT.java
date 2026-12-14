package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.IdempotencyConflictException;
import ec.gob.sumak.notification.application.InboxQueryService;
import ec.gob.sumak.notification.application.MarkReadService;
import ec.gob.sumak.notification.application.NotificationNotFoundException;
import ec.gob.sumak.notification.application.RequestNotificationCommand;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.RequestOutcome;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real PostgreSQL: migrations on an empty database, role isolation and the use cases through the
 * production adapters, built here the way the Spring configuration builds them.
 */
class NotificationPersistenceIT {
  private static final String SCOPE = "it-scope";
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static RequestNotificationService requests;
  private static InboxQueryService queries;
  private static MarkReadService markRead;

  @BeforeAll
  static void start() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    NotificationDatabase.bootstrapRoles(postgres);
    NotificationDatabase.migrate(postgres);
    var dataSource = NotificationDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    var store = new PostgresNotificationStore(jdbc);
    var unitOfWork =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    var policy =
        ResiliencePipeline.builder("notification-it", Idempotency.IDEMPOTENT)
            .timeout(Duration.ofSeconds(10))
            .build();
    requests = new RequestNotificationService(unitOfWork, store, store, policy, Clock.systemUTC());
    queries = new InboxQueryService(store, policy, Clock.systemUTC());
    markRead = new MarkReadService(unitOfWork, store, policy, Clock.systemUTC());
    jdbc.update(
        "INSERT INTO notification_template (id, code, channel, language, version, title, body)"
            + " VALUES (?, 'INCIDENT_STATUS', 'IN_APP', 'es', 1, 'Incidencia', 'Estado {{status}}')",
        UUID.randomUUID());
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static RequestNotificationCommand command(
      UUID recipient, UUID event, UUID commandId, String status) {
    return new RequestNotificationCommand(
        "INCIDENT_STATUS", recipient, event, commandId, Map.of("status", status));
  }

  private static int count(String table, String where, Object... args) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM " + table + " WHERE " + where, Integer.class, args);
  }

  @Test
  void migrationCreatesTablesOwnedByTheOwnerRole() throws SQLException {
    try (var connection = NotificationDatabase.admin(postgres, NotificationDatabase.DATABASE);
        var statement = connection.createStatement();
        var rows =
            statement.executeQuery(
                "SELECT tablename FROM pg_tables WHERE schemaname='public' AND tableowner ="
                    + " 'notification_owner' ORDER BY 1")) {
      var tables = new ArrayList<String>();
      while (rows.next()) {
        tables.add(rows.getString(1));
      }
      assertThat(tables)
          .contains(
              "notification_template",
              "notification_inbox",
              "idempotency_record",
              "flyway_schema_history");
    }
  }

  @Test
  void runtimeRoleHasNoDdlAndNoAccessToAnotherServiceDatabase() throws SQLException {
    try (var connection = NotificationDatabase.asRuntime(postgres);
        var statement = connection.createStatement()) {
      assertThatThrownBy(() -> statement.execute("CREATE TABLE intruder (id int)"))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() -> statement.execute("DROP TABLE notification_inbox"))
          .isInstanceOf(SQLException.class);
    }
    assertThatThrownBy(
            () -> NotificationDatabase.asRuntimeOn(postgres, NotificationDatabase.OTHER_DATABASE))
        .isInstanceOf(SQLException.class);
  }

  @Test
  void requestPersistsOneRowAndReplayHasNoSecondEffect() {
    var recipient = UUID.randomUUID();
    var event = UUID.randomUUID();
    var commandId = UUID.randomUUID();

    var first = requests.request(SCOPE, command(recipient, event, commandId, "CLOSED"));
    var replay = requests.request(SCOPE, command(recipient, event, commandId, "CLOSED"));

    assertThat(first.created()).isTrue();
    assertThat(replay.notificationId()).isEqualTo(first.notificationId());
    assertThat(replay.created()).isFalse();
    assertThat(count("notification_inbox", "recipient_ref = ?", recipient)).isEqualTo(1);
    assertThat(count("idempotency_record", "command_id = ?", commandId)).isEqualTo(1);
    assertThatThrownBy(() -> requests.request(SCOPE, command(recipient, event, commandId, "OTHER")))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void anotherCommandForTheSameNaturalKeyIsDeduplicatedAndAlsoRecorded() {
    var recipient = UUID.randomUUID();
    var event = UUID.randomUUID();
    var first = requests.request(SCOPE, command(recipient, event, UUID.randomUUID(), "A"));
    var second = requests.request(SCOPE, command(recipient, event, UUID.randomUUID(), "A"));

    assertThat(second.notificationId()).isEqualTo(first.notificationId());
    assertThat(count("notification_inbox", "recipient_ref = ?", recipient)).isEqualTo(1);
  }

  @Test
  void concurrentIdenticalCommandsHaveASingleEffect() throws Exception {
    var recipient = UUID.randomUUID();
    var cmd = command(recipient, UUID.randomUUID(), UUID.randomUUID(), "RACE");
    int threads = 6;
    var pool = Executors.newFixedThreadPool(threads);
    var start = new CountDownLatch(1);
    List<Future<RequestOutcome>> results = new ArrayList<>();
    for (int i = 0; i < threads; i++) {
      results.add(
          pool.submit(
              () -> {
                start.await();
                return requests.request(SCOPE, cmd);
              }));
    }
    start.countDown();
    int created = 0;
    var ids = new java.util.HashSet<UUID>();
    for (var result : results) {
      var outcome = result.get();
      ids.add(outcome.notificationId());
      if (outcome.created()) {
        created++;
      }
    }
    pool.shutdownNow();

    assertThat(created).isEqualTo(1);
    assertThat(ids).hasSize(1);
    assertThat(count("notification_inbox", "recipient_ref = ?", recipient)).isEqualTo(1);
  }

  @Test
  void listPagesUnreadCountAndOwnerOnlyMarkRead() {
    var recipient = UUID.randomUUID();
    List<UUID> ids = new ArrayList<>();
    for (int i = 0; i < 5; i++) {
      ids.add(
          requests
              .request(SCOPE, command(recipient, UUID.randomUUID(), UUID.randomUUID(), "S" + i))
              .notificationId());
    }

    var page1 = queries.myNotifications(recipient, false, 2, "");
    var page2 = queries.myNotifications(recipient, false, 2, page1.nextCursor());
    var page3 = queries.myNotifications(recipient, false, 2, page2.nextCursor());
    var seen = new ArrayList<UUID>();
    for (var page : List.of(page1, page2, page3)) {
      page.entries().forEach(e -> seen.add(e.notification().id()));
    }
    assertThat(seen).containsExactlyInAnyOrderElementsOf(ids).doesNotHaveDuplicates();
    assertThat(page3.nextCursor()).isEmpty();
    assertThat(
            page1
                .entries()
                .get(0)
                .template()
                .renderBody(page1.entries().get(0).notification().variables()))
        .startsWith("Estado S");

    assertThatThrownBy(() -> markRead.markRead(UUID.randomUUID(), ids.get(0)))
        .isInstanceOf(NotificationNotFoundException.class);
    var readAt = markRead.markRead(recipient, ids.get(0));
    assertThat(markRead.markRead(recipient, ids.get(0))).isEqualTo(readAt);
    assertThat(queries.countUnread(recipient)).isEqualTo(4);
    assertThat(queries.myNotifications(recipient, true, 0, "").entries()).hasSize(4);
  }

  @Test
  void payloadColumnHoldsOnlyTheAllowedVariables() {
    var recipient = UUID.randomUUID();
    requests.request(SCOPE, command(recipient, UUID.randomUUID(), UUID.randomUUID(), "ONLY"));
    String payload =
        jdbc.queryForObject(
            "SELECT payload_redacted::text FROM notification_inbox WHERE recipient_ref = ?",
            String.class,
            recipient);
    assertThat(payload)
        .contains("\"status\"")
        .contains("ONLY")
        .doesNotContain(recipient.toString());
  }
}
