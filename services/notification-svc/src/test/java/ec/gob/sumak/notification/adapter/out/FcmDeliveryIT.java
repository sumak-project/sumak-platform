package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.notification.application.DomainEvent;
import ec.gob.sumak.notification.application.EventNotificationMapper;
import ec.gob.sumak.notification.application.FcmDeliveryService;
import ec.gob.sumak.notification.application.ProcessDomainEventService;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.TelegramDeliveryService;
import ec.gob.sumak.notification.application.port.FcmDispatcher;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.resilience.Idempotency;
import ec.gob.sumak.resilience.ResiliencePipeline;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real PostgreSQL: migration V6 on top of V1..V5 and the per-device FCM fan-out built with the
 * production stores. The FCM provider is faked; sends are deferred so a test can revoke a device
 * between the commit and the send.
 */
class FcmDeliveryIT {
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresDeviceStore devices;
  private static PostgresFcmDeliveryStore fcmDeliveries;
  private static PostgresEventStore events;
  private static ProcessDomainEventService service;
  private static FcmDeliveryService fcmService;
  private static final List<FcmDispatcher.Message> PUSHED = new ArrayList<>();
  private static final List<Runnable> DEFERRED = new ArrayList<>();

  @BeforeAll
  static void start() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    NotificationDatabase.bootstrapRoles(postgres);
    NotificationDatabase.migrate(postgres);
    var dataSource = NotificationDatabase.runtimeDataSource(postgres);
    jdbc = new JdbcTemplate(dataSource);
    var unitOfWork =
        new TransactionalUnitOfWork(
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    var store = new PostgresNotificationStore(jdbc);
    events = new PostgresEventStore(jdbc);
    devices = new PostgresDeviceStore(jdbc);
    fcmDeliveries = new PostgresFcmDeliveryStore(jdbc);
    var policy =
        ResiliencePipeline.builder("it-fcm", Idempotency.IDEMPOTENT)
            .timeout(Duration.ofSeconds(10))
            .build();
    fcmService =
        new FcmDeliveryService(
            fcmDeliveries,
            devices,
            store,
            message -> {
              PUSHED.add(message);
              return new FcmDispatcher.Attempt(FcmDispatcher.Outcome.SENT, null);
            },
            Clock.systemUTC());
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
            new RequestNotificationService(unitOfWork, store, store, policy, Clock.systemUTC()),
            events,
            events,
            events,
            events,
            telegram,
            policy,
            Runnable::run,
            true,
            new ProcessDomainEventService.FcmChannel(
                devices, fcmDeliveries, fcmService, DEFERRED::add));
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  @BeforeEach
  void reset() {
    PUSHED.clear();
    DEFERRED.clear();
  }

  private static DomainEvent suspended(UUID user) {
    return new DomainEvent(
        UUID.randomUUID(),
        "AccountSuspended",
        Instant.now(),
        user,
        Map.of("accountRef", user.toString(), "status", "SUSPENDED"));
  }

  private static void register(UUID user, String key, String token) {
    devices.upsert(UUID.randomUUID(), user, key, "WEB", token);
  }

  @Test
  void v6AppliesOnTopOfV1ToV5() {
    assertThat(
            jdbc.queryForObject(
                "SELECT max(version::int) FROM flyway_schema_history WHERE success", Integer.class))
        .isGreaterThanOrEqualTo(6);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.columns WHERE table_name ="
                    + " 'notification_delivery' AND column_name = 'destination_ref'",
                Integer.class))
        .isEqualTo(1);
  }

  @Test
  void twoDevicesYieldTwoRowsWithDistinctDestinationsAndARedeliveryAddsNone() {
    var user = UUID.randomUUID();
    register(user, "device-key-1", "synthetic-token-one-AAAA1111");
    register(user, "device-key-2", "synthetic-token-two-BBBB2222");
    var event = suspended(user);

    assertThat(service.process(event)).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(service.process(event)).isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);

    var destinations =
        jdbc.queryForList(
            "SELECT destination_ref FROM notification_delivery WHERE recipient_ref = ?"
                + " AND channel = 'FCM'",
            UUID.class,
            user);
    assertThat(destinations).hasSize(2).doesNotHaveDuplicates();
    assertThat(DEFERRED).hasSize(2);
    DEFERRED.forEach(Runnable::run);
    assertThat(PUSHED).hasSize(2);
    assertThat(
            jdbc.queryForList(
                "SELECT status FROM notification_delivery WHERE recipient_ref = ?"
                    + " AND channel = 'FCM'",
                String.class,
                user))
        .containsOnly("SENT");
  }

  @Test
  void theUniquenessIsPerEventAndDestination() {
    var user = UUID.randomUUID();
    register(user, "device-key-1", "synthetic-token-one-AAAA1111");
    var device = devices.activeDeviceIds(user).get(0);
    var event = UUID.randomUUID();
    var first =
        new ec.gob.sumak.notification.application.port.FcmDeliveryStore.Delivery(
            UUID.randomUUID(), event, user, device, "LOGIN_SUCCEEDED", Map.of(), 0);
    var again =
        new ec.gob.sumak.notification.application.port.FcmDeliveryStore.Delivery(
            UUID.randomUUID(), event, user, device, "LOGIN_SUCCEEDED", Map.of(), 0);
    assertThat(fcmDeliveries.insertPending(first)).isTrue();
    assertThat(fcmDeliveries.insertPending(again)).isFalse();
  }

  @Test
  void theTelegramSweepNeverReturnsFcmRowsAndViceVersa() {
    var user = UUID.randomUUID();
    register(user, "device-key-1", "synthetic-token-one-AAAA1111");
    service.process(suspended(user));
    var fcmId =
        jdbc.queryForObject(
            "SELECT id FROM notification_delivery WHERE recipient_ref = ? AND channel = 'FCM'",
            UUID.class,
            user);
    var later = Instant.now().plus(Duration.ofMinutes(1));
    assertThat(events.stalePending(later, 1000)).doesNotContain(fcmId);
    assertThat(fcmDeliveries.stalePending(later, 1000)).contains(fcmId);
  }

  @Test
  void aDeviceRevokedBeforeTheSendGetsNoDestinationAndTheDispatcherIsNeverCalled() {
    var user = UUID.randomUUID();
    register(user, "device-key-1", "synthetic-token-one-AAAA1111");
    service.process(suspended(user));
    devices.revokeAll(user);
    DEFERRED.forEach(Runnable::run);

    assertThat(PUSHED).isEmpty();
    var row =
        jdbc.queryForMap(
            "SELECT status, terminal_reason_code FROM notification_delivery"
                + " WHERE recipient_ref = ? AND channel = 'FCM'",
            user);
    assertThat(row.get("status")).isEqualTo("FAILED");
    assertThat(row.get("terminal_reason_code")).isEqualTo("NO_DESTINATION");
  }

  @Test
  void logoutRevokesDevicesInTheSameTransactionAndCreatesNoFcmRows() {
    var user = UUID.randomUUID();
    register(user, "device-key-1", "synthetic-token-one-AAAA1111");
    var logout =
        new DomainEvent(UUID.randomUUID(), "KeycloakLogout", Instant.now(), user, Map.of());
    assertThat(service.process(logout)).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(devices.activeDeviceIds(user)).isEmpty();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM notification_delivery WHERE recipient_ref = ?"
                    + " AND channel = 'FCM'",
                Integer.class,
                user))
        .isZero();
    assertThat(DEFERRED).isEmpty();
  }
}
