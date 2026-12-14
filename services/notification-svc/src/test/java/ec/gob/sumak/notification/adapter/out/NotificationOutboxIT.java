package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.notification.application.DomainEvent;
import ec.gob.sumak.notification.application.EventDigestMismatchException;
import ec.gob.sumak.notification.application.EventNotificationMapper;
import ec.gob.sumak.notification.application.MarkReadService;
import ec.gob.sumak.notification.application.NotificationEventRecorder;
import ec.gob.sumak.notification.application.ProcessDomainEventService;
import ec.gob.sumak.notification.application.RequestNotificationCommand;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.TelegramDeliveryService;
import ec.gob.sumak.notification.application.port.DeliveryStore;
import ec.gob.sumak.notification.application.port.EventInbox.Registration;
import ec.gob.sumak.notification.application.port.FcmDeliveryStore;
import ec.gob.sumak.notification.application.port.OutboxStore;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real PostgreSQL, migration V7: the outbox row commits or rolls back with the inbox change, the
 * relay leases by recipient key and version order, the inbox digest rejects a reused event id and a
 * suspension cancels only unsent external deliveries. Synthetic data only; fixed ids where log or
 * row content is asserted.
 */
class NotificationOutboxIT {
  private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static DataSource dataSource;
  private static JdbcTemplate jdbc;
  private static TransactionalUnitOfWork unitOfWork;
  private static PostgresNotificationStore store;
  private static PostgresEventStore events;
  private static PostgresFcmDeliveryStore fcmDeliveries;
  private static PostgresOutboxStore outbox;
  private static RequestNotificationService requests;
  private static MarkReadService reads;
  private static ProcessDomainEventService service;

  @BeforeAll
  static void start() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    NotificationDatabase.bootstrapRoles(postgres);
    NotificationDatabase.migrate(postgres);
    dataSource = NotificationDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    unitOfWork =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    store = new PostgresNotificationStore(jdbc);
    events = new PostgresEventStore(jdbc);
    fcmDeliveries = new PostgresFcmDeliveryStore(jdbc);
    outbox = new PostgresOutboxStore(jdbc);
    var policy =
        ResiliencePipeline.builder("it-outbox", Idempotency.IDEMPOTENT)
            .timeout(Duration.ofSeconds(10))
            .build();
    var recorder = new NotificationEventRecorder(outbox, Clock.systemUTC(), "dev");
    requests =
        new RequestNotificationService(
            unitOfWork, store, store, policy, Clock.systemUTC(), recorder);
    reads = new MarkReadService(unitOfWork, store, policy, Clock.systemUTC(), recorder);
    var telegram =
        new TelegramDeliveryService(
            events,
            events,
            message -> new TelegramDispatcher.Attempt(TelegramDispatcher.Outcome.SENT, null),
            Clock.systemUTC());
    service =
        new ProcessDomainEventService(
            unitOfWork,
            new EventNotificationMapper(),
            requests,
            events,
            events,
            events,
            events,
            telegram,
            policy,
            Runnable::run,
            false,
            null,
            null,
            events);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  @BeforeEach
  void empty() {
    jdbc.update("DELETE FROM outbox_event");
  }

  private static int outboxRows() {
    return jdbc.queryForObject("SELECT count(*) FROM outbox_event", Integer.class);
  }

  private static RequestNotificationCommand command(UUID recipient) {
    return new RequestNotificationCommand(
        "IDENTITY_LINKED",
        recipient,
        UUID.randomUUID(),
        UUID.randomUUID(),
        Map.of("occurred_at", NOW.toString()));
  }

  @Test
  void aNewNotificationAndItsFirstReadWriteOneOutboxRowEachInTheirTransaction() {
    var recipient = UUID.fromString("00000000-0000-4000-8000-000000000a01");
    var command = command(recipient);
    var created = requests.request("scope", command);
    requests.request("scope", command);

    assertThat(outboxRows()).isEqualTo(1);
    var row =
        jdbc.queryForMap(
            "SELECT event_type, destination, state, attempts, aggregate_type, aggregate_ref,"
                + " aggregate_version, payload->'payload'->>'recipientRef' AS recipient,"
                + " payload->'payload'->>'type' AS type, payload->>'audience' AS audience"
                + " FROM outbox_event");
    assertThat(row)
        .containsEntry("event_type", "NotificationCreated")
        .containsEntry("destination", "KAFKA")
        .containsEntry("state", "PENDING")
        .containsEntry("attempts", 0)
        .containsEntry("aggregate_type", "notification")
        .containsEntry("aggregate_ref", created.notificationId())
        .containsEntry("aggregate_version", 1L)
        .containsEntry("recipient", recipient.toString())
        .containsEntry("type", "IDENTITY_LINKED")
        .containsEntry("audience", "restricted");

    reads.markRead(recipient, created.notificationId());
    reads.markRead(recipient, created.notificationId());

    assertThat(
            jdbc.queryForList(
                "SELECT event_type || ':' || aggregate_version FROM outbox_event"
                    + " ORDER BY aggregate_version",
                String.class))
        .containsExactly("NotificationCreated:1", "NotificationRead:2");
  }

  @Test
  void aRolledBackTransactionWritesNoNotificationAndNoOutboxRow() {
    var recipient = UUID.fromString("00000000-0000-4000-8000-000000000a02");
    var recorder = new NotificationEventRecorder(outbox, Clock.systemUTC(), "dev");

    assertThatThrownBy(
            () ->
                unitOfWork.inTransaction(
                    () -> {
                      recorder.created(UUID.randomUUID(), recipient, "IDENTITY_LINKED", 1);
                      throw new IllegalStateException("force rollback");
                    }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(outboxRows()).isZero();
  }

  @Test
  void leaseKeysByRecipientKeepsVersionOrderAndHonoursTheLease() {
    var recipient = UUID.fromString("00000000-0000-4000-8000-000000000a03");
    var created = requests.request("scope", command(recipient));
    reads.markRead(recipient, created.notificationId());

    OutboxStore relay = outbox;
    var first = relay.lease(10, NOW, NOW.plus(Duration.ofMinutes(2)));
    assertThat(first).hasSize(1);
    assertThat(first.getFirst().eventType()).isEqualTo("NotificationCreated");
    assertThat(first.getFirst().key()).isEqualTo(recipient);
    assertThat(relay.lease(10, NOW, NOW.plus(Duration.ofMinutes(2)))).isEmpty();

    relay.markPublished(first.getFirst(), NOW);
    var second = relay.lease(10, NOW.plusSeconds(1), NOW.plus(Duration.ofMinutes(2)));
    assertThat(second).hasSize(1);
    assertThat(second.getFirst().eventType()).isEqualTo("NotificationRead");
    assertThat(second.getFirst().key()).isEqualTo(recipient);

    relay.reschedule(second.getFirst(), NOW.plusSeconds(5));
    assertThat(jdbc.queryForObject("SELECT max(attempts) FROM outbox_event", Integer.class))
        .isEqualTo(1);
  }

  @Test
  void theMigrationConstraintsRejectBadOutboxRows() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO outbox_event (event_id, aggregate_type, aggregate_ref,"
                        + " aggregate_version, event_type, schema_version, destination, payload,"
                        + " occurred_at) VALUES (gen_random_uuid(), 't', gen_random_uuid(), 1,"
                        + " 'E', 1, 'SMTP', '{}'::jsonb, now())"))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO inbox_event (event_id, event_type, payload_digest)"
                        + " VALUES (gen_random_uuid(), 'E', 'not-a-digest')"))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void inboxDigestRecordsOnceAndTellsDuplicateFromMismatch() {
    var id = UUID.fromString("00000000-0000-4000-8000-000000000b01");
    var digest = "a".repeat(64);

    assertThat(events.register(id, "AccountSuspended", digest)).isEqualTo(Registration.RECORDED);
    assertThat(events.register(id, "AccountSuspended", digest)).isEqualTo(Registration.DUPLICATE);
    assertThat(events.register(id, "AccountSuspended", "b".repeat(64)))
        .isEqualTo(Registration.DIGEST_MISMATCH);
    assertThat(
            jdbc.queryForObject(
                "SELECT payload_digest FROM inbox_event WHERE event_id = ?", String.class, id))
        .isEqualTo(digest);
  }

  @Test
  void aRowFromBeforeV7WithoutDigestIsADuplicateNeverAMismatch() {
    var id = UUID.fromString("00000000-0000-4000-8000-000000000b02");
    jdbc.update(
        "INSERT INTO inbox_event (event_id, event_type) VALUES (?, 'AccountSuspended')", id);

    assertThat(events.register(id, "AccountSuspended", "c".repeat(64)))
        .isEqualTo(Registration.DUPLICATE);
  }

  @Test
  void aReusedEventIdWithOtherContentHasNoEffect() {
    var user = UUID.fromString("00000000-0000-4000-8000-000000000b03");
    var id = UUID.fromString("00000000-0000-4000-8000-000000000b04");
    var original = suspended(id, user, "SUSPENDED");
    assertThat(service.process(original)).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);

    assertThatThrownBy(() -> service.process(suspended(id, user, "TAMPERED")))
        .isInstanceOf(EventDigestMismatchException.class);
    assertThat(service.process(original)).isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);

    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM notification_inbox WHERE recipient_ref = ?",
                Integer.class,
                user))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT payload_digest FROM inbox_event WHERE event_id = ?", String.class, id))
        .isEqualTo(original.digest());
  }

  @Test
  void aSuspensionCancelsOnlyUnsentExternalDeliveriesOfThatAccount() {
    var user = UUID.fromString("00000000-0000-4000-8000-000000000c01");
    var other = UUID.fromString("00000000-0000-4000-8000-000000000c02");
    var telegramPending = UUID.fromString("00000000-0000-4000-8000-000000000c11");
    var telegramSent = UUID.fromString("00000000-0000-4000-8000-000000000c12");
    var fcmPending = UUID.fromString("00000000-0000-4000-8000-000000000c13");
    var fcmInFlight = UUID.fromString("00000000-0000-4000-8000-000000000c14");
    var otherPending = UUID.fromString("00000000-0000-4000-8000-000000000c15");
    var vars = Map.of("occurred_at", "x");
    events.insertPending(
        new DeliveryStore.Delivery(
            telegramPending, UUID.randomUUID(), user, "LOGIN_SUCCEEDED", vars, 0));
    events.insertPending(
        new DeliveryStore.Delivery(
            telegramSent, UUID.randomUUID(), user, "LOGIN_SUCCEEDED", vars, 0));
    events.finish(telegramSent, DeliveryStore.Status.SENT, null);
    fcmDeliveries.insertPending(
        new FcmDeliveryStore.Delivery(
            fcmPending, UUID.randomUUID(), user, UUID.randomUUID(), "LOGIN_SUCCEEDED", vars, 0));
    fcmDeliveries.insertPending(
        new FcmDeliveryStore.Delivery(
            fcmInFlight, UUID.randomUUID(), user, UUID.randomUUID(), "LOGIN_SUCCEEDED", vars, 0));
    fcmDeliveries.claim(fcmInFlight);
    events.insertPending(
        new DeliveryStore.Delivery(
            otherPending, UUID.randomUUID(), other, "LOGIN_SUCCEEDED", vars, 0));
    // An earlier in-app notification of the account stays.
    requests.request("scope", command(user));

    var id = UUID.fromString("00000000-0000-4000-8000-000000000c21");
    assertThat(service.process(suspended(id, user, "SUSPENDED")))
        .isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(service.process(suspended(id, user, "SUSPENDED")))
        .isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);

    assertThat(status(telegramPending)).isEqualTo("CANCELLED:ACCOUNT_SUSPENDED");
    assertThat(status(fcmPending)).isEqualTo("CANCELLED:ACCOUNT_SUSPENDED");
    assertThat(status(telegramSent)).startsWith("SENT");
    assertThat(status(fcmInFlight)).isEqualTo("UNKNOWN:IN_FLIGHT");
    assertThat(status(otherPending)).startsWith("PENDING");
    assertThat(events.claim(telegramPending)).isEmpty();
    assertThat(fcmDeliveries.claim(fcmPending)).isEmpty();
    assertThat(events.cancelPending(user)).isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM notification_inbox WHERE recipient_ref = ?",
                Integer.class,
                user))
        .isEqualTo(2);
  }

  private static String status(UUID deliveryId) {
    return jdbc.queryForObject(
        "SELECT status || ':' || coalesce(terminal_reason_code, '') FROM notification_delivery"
            + " WHERE id = ?",
        String.class,
        deliveryId);
  }

  private static DomainEvent suspended(UUID id, UUID user, String status) {
    return new DomainEvent(
        id, "AccountSuspended", NOW, user, Map.of("accountRef", user.toString(), "status", status));
  }
}
