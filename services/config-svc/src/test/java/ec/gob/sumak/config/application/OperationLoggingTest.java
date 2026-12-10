package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.EventPublicationException;
import ec.gob.sumak.config.application.port.NotificationDeliveryStore;
import ec.gob.sumak.config.application.port.NotificationGateway;
import ec.gob.sumak.config.application.port.OutboxMessage;
import ec.gob.sumak.config.application.port.OutboxStore;
import ec.gob.sumak.config.logging.LogCapture;
import ec.gob.sumak.logging.CorrelationId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Key flows of the application layer emit the standard fields and nothing sensitive. */
class OperationLoggingTest {
  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  @Test
  void unacknowledgedOutboxEventWarnsWithOperationAndErrorCode() {
    var message =
        new OutboxMessage(
            UUID.randomUUID(), UUID.randomUUID(), "ConfigurationRulePublished", "{}", 0, NOW);
    var store = new LeaseStore(message);
    var relay =
        new OutboxRelayService(
            store,
            ignored -> {
              throw new EventPublicationException("event was not acknowledged", null);
            },
            CLOCK,
            10,
            Duration.ofMinutes(2));

    try (var capture = new LogCapture();
        var scope = CorrelationId.open("corr-relay-0001")) {
      relay.relayBatch();

      var warn = capture.lines().stream().filter(l -> l.contains("\"level\":\"WARN\"")).findFirst();
      assertThat(warn).isPresent();
      assertThat(warn.get())
          .contains("\"service\":\"config-svc\"")
          .contains("\"timestamp\":")
          .contains("\"environment\":\"dev\"")
          .contains("\"correlation_id\":\"corr-relay-0001\"")
          .contains("\"operation\":\"relay_outbox\"")
          .contains("\"error_code\":\"EVENT_NOT_ACKNOWLEDGED\"");
    }
  }

  @Test
  void finishedNotificationLogsInfoWithDurationAndNoPayload() {
    var notification =
        new ConfigRuleNotification(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "SPRINT1_TEST_CHAT",
            "AGE_THRESHOLDS",
            3,
            NOW,
            NOW);
    NotificationDeliveryStore store =
        new NotificationDeliveryStore() {
          @Override
          public Optional<ConfigRuleNotification> claimNext(Instant now, Instant after) {
            return Optional.of(notification);
          }

          @Override
          public void record(ConfigRuleNotification n, State state, String reason) {}
        };
    NotificationGateway gateway =
        (n, sentAt) -> new NotificationGateway.Attempt(NotificationGateway.Outcome.SENT, "SENT");
    var service = new NotificationWebhookService(store, gateway, CLOCK, delay -> {}, () -> 0.5);

    try (var capture = new LogCapture()) {
      service.deliverNext();

      var info = capture.lines().stream().filter(l -> l.contains("\"level\":\"INFO\"")).toList();
      assertThat(info).hasSize(1);
      assertThat(info.getFirst())
          .contains("\"operation\":\"notify_webhook\"")
          .contains("\"duration_ms\":")
          .doesNotContain("error_code")
          .doesNotContain("SPRINT1_TEST_CHAT");
    }
  }

  @Test
  void failedNotificationWarnsWithErrorCode() {
    var notification =
        new ConfigRuleNotification(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "SPRINT1_TEST_CHAT",
            "AGE_THRESHOLDS",
            3,
            NOW,
            NOW);
    NotificationDeliveryStore store =
        new NotificationDeliveryStore() {
          @Override
          public Optional<ConfigRuleNotification> claimNext(Instant now, Instant after) {
            return Optional.of(notification);
          }

          @Override
          public void record(ConfigRuleNotification n, State state, String reason) {}
        };
    NotificationGateway gateway =
        (n, sentAt) ->
            new NotificationGateway.Attempt(NotificationGateway.Outcome.FAILED, "HTTP_401");
    var service = new NotificationWebhookService(store, gateway, CLOCK, delay -> {}, () -> 0.5);

    try (var capture = new LogCapture()) {
      service.deliverNext();

      assertThat(capture.output())
          .contains("\"level\":\"WARN\"")
          .contains("\"error_code\":\"HTTP_401\"")
          .contains("\"operation\":\"notify_webhook\"");
    }
  }

  private record LeaseStore(OutboxMessage message) implements OutboxStore {
    @Override
    public List<OutboxMessage> lease(int limit, Instant now, Instant leaseUntil) {
      return List.of(message);
    }

    @Override
    public void markPublished(OutboxMessage m, Instant publishedAt) {}

    @Override
    public void reschedule(OutboxMessage m, Instant nextAttemptAt) {}
  }
}
