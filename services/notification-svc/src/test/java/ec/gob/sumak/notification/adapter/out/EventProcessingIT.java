package ec.gob.sumak.notification.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.notification.application.DomainEvent;
import ec.gob.sumak.notification.application.EventNotificationMapper;
import ec.gob.sumak.notification.application.ProcessDomainEventService;
import ec.gob.sumak.notification.application.RequestNotificationService;
import ec.gob.sumak.notification.application.TelegramDeliveryService;
import ec.gob.sumak.notification.application.port.DeliveryStore.Status;
import ec.gob.sumak.notification.application.port.TelegramDispatcher;
import ec.gob.sumak.notification.domain.MessageTemplate;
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
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real PostgreSQL: migration V3 (tables, constraints, seeded templates) and the event slice built
 * with the production stores, as the Spring configuration builds it.
 */
class EventProcessingIT {
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresEventStore events;
  private static ProcessDomainEventService service;
  private static TelegramDeliveryService telegram;
  private static final List<TelegramDispatcher.Message> SENT = new ArrayList<>();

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
    var policy =
        ResiliencePipeline.builder("it-event", Idempotency.IDEMPOTENT)
            .timeout(Duration.ofSeconds(10))
            .build();
    telegram =
        new TelegramDeliveryService(
            events,
            events,
            message -> {
              SENT.add(message);
              return new TelegramDispatcher.Attempt(TelegramDispatcher.Outcome.SENT, null);
            },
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
            true);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  @Test
  void migrationSeedsBothChannelsWithOnlyAllowlistedTelegramVariables() {
    var allowed =
        java.util.Set.of("occurred_at", "status", "rule_code", "rule_version", "effective_from");
    var codes =
        List.of(
            "IDENTITY_LINKED",
            "ROLE_ASSIGNMENT_CHANGED",
            "ACCOUNT_SUSPENDED",
            "PROFILE_COMPLETED",
            "PROFILE_UPDATED",
            "CONSENT_CHANGED",
            "CONFIG_RULE_PUBLISHED",
            "LOGIN_SUCCEEDED",
            "LOGOUT_SUCCEEDED",
            "SESSION_REPLACED",
            "INCIDENT_STATUS_CHANGED");
    for (String channel : List.of("IN_APP", "TELEGRAM")) {
      for (String code : codes) {
        var templates =
            jdbc.query(
                "SELECT id, code, language, version, title, body FROM notification_template"
                    + " WHERE code = ? AND channel = ? AND language = 'es' AND active",
                (rs, row) ->
                    new MessageTemplate(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("language"),
                        rs.getInt("version"),
                        rs.getString("title"),
                        rs.getString("body")),
                code,
                channel);
        assertThat(templates).as(channel + " " + code).hasSize(1);
        assertThat(code).matches("[A-Z][A-Z0-9_]{0,44}");
        assertThat(allowed).containsAll(templates.get(0).declaredVariables());
      }
    }
    assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_template", Integer.class))
        .isEqualTo(35);
  }

  @Test
  void theSameIdentityEventTwiceYieldsOneNotificationOneDeliveryAndOneSend() {
    var user = UUID.randomUUID();
    events.upsert(UUID.randomUUID(), user, "a".repeat(64), "777");
    var event =
        new DomainEvent(
            UUID.randomUUID(),
            "AccountSuspended",
            Instant.now(),
            user,
            Map.of("accountRef", user.toString(), "status", "SUSPENDED"));
    int before = SENT.size();

    assertThat(service.process(event)).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(service.process(event)).isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);

    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM notification_inbox WHERE recipient_ref = ?",
                Integer.class,
                user))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM inbox_event WHERE event_id = ?",
                Integer.class,
                event.eventId()))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForList(
                "SELECT status FROM notification_delivery WHERE recipient_ref = ?",
                String.class,
                user))
        .containsExactly("SENT");
    assertThat(SENT).hasSize(before + 1);
    assertThat(SENT.get(before).chatId()).isEqualTo("777");
  }

  @Test
  void anIncidentStatusChangeUsesTheNewTemplateOnceOnTheSeededSchema() {
    var user = UUID.randomUUID();
    var event =
        new DomainEvent(
            UUID.randomUUID(),
            "IncidentStatusChanged",
            Instant.parse("2026-12-19T12:00:00Z"),
            UUID.randomUUID(),
            Map.of("recipientRef", user.toString(), "status", "ACCEPTED"));

    assertThat(service.process(event)).isEqualTo(ProcessDomainEventService.Outcome.PROCESSED);
    assertThat(service.process(event)).isEqualTo(ProcessDomainEventService.Outcome.DUPLICATE);

    assertThat(
            jdbc.queryForList(
                "SELECT t.version FROM notification_inbox n JOIN notification_template t"
                    + " ON t.id = n.template_id WHERE n.recipient_ref = ?",
                Integer.class,
                user))
        .containsExactly(2);
  }

  @Test
  void claimMovesPendingOutOfPendingSoACrashNeverResends() {
    var user = UUID.randomUUID();
    var delivery =
        new ec.gob.sumak.notification.application.port.DeliveryStore.Delivery(
            UUID.randomUUID(),
            UUID.randomUUID(),
            user,
            "LOGIN_SUCCEEDED",
            Map.of("occurred_at", "x"),
            0);
    assertThat(events.insertPending(delivery)).isTrue();
    assertThat(events.insertPending(delivery)).isFalse();
    assertThat(events.stalePending(Instant.now().plus(Duration.ofMinutes(1)), 10))
        .contains(delivery.id());
    assertThat(events.claim(delivery.id())).isPresent();
    assertThat(events.claim(delivery.id())).isEmpty();
    assertThat(
            jdbc.queryForObject(
                "SELECT status || ':' || terminal_reason_code FROM notification_delivery WHERE id = ?",
                String.class,
                delivery.id()))
        .isEqualTo("UNKNOWN:IN_FLIGHT");
    events.finish(delivery.id(), Status.SENT, null);
    assertThat(events.stalePending(Instant.now().plus(Duration.ofMinutes(1)), 10))
        .doesNotContain(delivery.id());
  }

  @Test
  void destinationUpsertReportsChangesAndUnlinkDeactivates() {
    var user = UUID.randomUUID();
    assertThat(events.upsert(UUID.randomUUID(), user, "b".repeat(64), "1"))
        .isEqualTo(ec.gob.sumak.notification.application.port.DestinationStore.UpsertResult.LINKED);
    assertThat(events.upsert(UUID.randomUUID(), user, "b".repeat(64), "1"))
        .isEqualTo(
            ec.gob.sumak.notification.application.port.DestinationStore.UpsertResult.UNCHANGED);
    assertThat(events.upsert(UUID.randomUUID(), user, "b".repeat(64), "2"))
        .isEqualTo(ec.gob.sumak.notification.application.port.DestinationStore.UpsertResult.LINKED);
    assertThat(events.activeChatId(user)).contains("2");
    assertThat(events.deactivate(user)).isTrue();
    assertThat(events.hasActive(user)).isFalse();
    assertThat(events.upsert(UUID.randomUUID(), user, "b".repeat(64), "2"))
        .isEqualTo(ec.gob.sumak.notification.application.port.DestinationStore.UpsertResult.LINKED);
  }

  @Test
  void pendingLinkTokenIsUnusedAndUnexpiredOnly() {
    var user = UUID.randomUUID();
    var now = java.time.Instant.now();
    assertThat(events.hasPending(user, now)).isFalse();
    events.issue("h".repeat(64), user, "Ana", null, now.plusSeconds(900));
    assertThat(events.hasPending(user, now)).isTrue();
    assertThat(events.hasPending(user, now.plusSeconds(901))).isFalse();
    assertThat(events.claim("h".repeat(64), "c".repeat(64), now)).isPresent();
    assertThat(events.hasPending(user, now)).isFalse();
  }

  @Test
  void broadcastReachesKnownRecipientsFromInboxAndDestinationsWithACap() {
    var known = UUID.randomUUID();
    events.upsert(UUID.randomUUID(), known, "c".repeat(64), "9");
    assertThat(events.knownRecipients(500)).contains(known);
    assertThat(events.knownRecipients(1)).hasSize(1);
    var event =
        new DomainEvent(
            UUID.randomUUID(),
            "ConfigurationRulePublished",
            Instant.now(),
            UUID.randomUUID(),
            Map.of("ruleCode", "R1", "version", "2", "effectiveFrom", "2026-12-08T00:00:00Z"));
    service.process(event);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM notification_inbox WHERE recipient_ref = ? AND event_ref = ?",
                Integer.class,
                known,
                event.eventId()))
        .isEqualTo(1);
  }
}
