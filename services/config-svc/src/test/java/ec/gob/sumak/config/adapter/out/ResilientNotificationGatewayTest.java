package ec.gob.sumak.config.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.NotificationGateway;
import ec.gob.sumak.config.application.port.NotificationGateway.Attempt;
import ec.gob.sumak.config.application.port.NotificationGateway.Outcome;
import ec.gob.sumak.config.logging.LogCapture;
import ec.gob.sumak.resilience.ResilienceTelemetry;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * SCRUM-355: the webhook is a POST that can send a message, so it is NON_IDEMPOTENT: timeout and
 * circuit breaker only. This decorator never repeats a send; the delivery state machine of {@code
 * NotificationWebhookService} owns retries and their uncertainty.
 */
class ResilientNotificationGatewayTest {
  private static final ConfigRuleNotification NOTIFICATION =
      new ConfigRuleNotification(
          UUID.randomUUID(),
          UUID.randomUUID(),
          "SYNTHETIC_CHAT",
          "AGE_THRESHOLDS",
          2,
          Instant.parse("2026-06-01T05:00:00Z"),
          Instant.parse("2026-05-01T08:00:00Z"));
  private static final Instant NOW = Instant.parse("2026-05-01T08:00:01Z");

  private final AtomicInteger calls = new AtomicInteger();

  private ResilientNotificationGateway wrap(
      NotificationGateway delegate, Duration timeout, int threshold) {
    return new ResilientNotificationGateway(
        delegate,
        new ResilienceSettings(timeout, 3, Duration.ofMillis(1), threshold, Duration.ofSeconds(30)),
        ResilienceTelemetry.noop());
  }

  private NotificationGateway answering(Outcome outcome, String reason) {
    return (notification, sentAt) -> {
      calls.incrementAndGet();
      return new Attempt(outcome, reason);
    };
  }

  @Test
  void anUncertainSendIsNeverRepeatedByTheDecorator() {
    var gateway = wrap(answering(Outcome.RETRY_UNCERTAIN, "TIMEOUT"), Duration.ofSeconds(2), 10);
    assertThat(gateway.send(NOTIFICATION, NOW))
        .isEqualTo(new Attempt(Outcome.RETRY_UNCERTAIN, "TIMEOUT"));
    assertThat(calls).hasValue(1);
  }

  @Test
  void terminalAndNotSentAnswersPassThroughAndDoNotOpenTheCircuit() {
    var sent = wrap(answering(Outcome.SENT, "SENT"), Duration.ofSeconds(2), 1);
    var limited = wrap(answering(Outcome.RETRY_NOT_SENT, "HTTP_429"), Duration.ofSeconds(2), 1);
    var rejected = wrap(answering(Outcome.FAILED, "HTTP_401"), Duration.ofSeconds(2), 1);
    for (int i = 0; i < 3; i++) {
      assertThat(sent.send(NOTIFICATION, NOW).outcome()).isEqualTo(Outcome.SENT);
      assertThat(limited.send(NOTIFICATION, NOW).reason()).isEqualTo("HTTP_429");
      assertThat(rejected.send(NOTIFICATION, NOW).outcome()).isEqualTo(Outcome.FAILED);
    }
    assertThat(calls).hasValue(9);
  }

  @Test
  void circuitOpensAfterConfiguredFailuresAndAnswersNotSentWithoutCallingOut() {
    var gateway =
        wrap(answering(Outcome.RETRY_UNCERTAIN, "NETWORK_ERROR"), Duration.ofSeconds(2), 3);
    for (int i = 0; i < 3; i++) {
      gateway.send(NOTIFICATION, NOW);
    }
    try (var capture = new LogCapture()) {
      var refused = gateway.send(NOTIFICATION, NOW);
      assertThat(refused).isEqualTo(new Attempt(Outcome.RETRY_NOT_SENT, "CIRCUIT_OPEN"));
      assertThat(capture.output())
          .contains("\"level\":\"WARN\"")
          .contains("\"operation\":\"webhook_send\"")
          .contains("\"error_code\":\"WEBHOOK_CIRCUIT_OPEN\"")
          .doesNotContain("SYNTHETIC_CHAT");
    }
    assertThat(calls).hasValue(3);
  }

  @Test
  void aHangingSendTimesOutAsUncertain() {
    NotificationGateway hung =
        (notification, sentAt) -> {
          calls.incrementAndGet();
          try {
            Thread.sleep(5_000);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
          }
          return new Attempt(Outcome.SENT, "SENT");
        };
    var attempt = wrap(hung, Duration.ofMillis(50), 10).send(NOTIFICATION, NOW);
    assertThat(attempt).isEqualTo(new Attempt(Outcome.RETRY_UNCERTAIN, "TIMEOUT"));
    assertThat(calls).hasValue(1);
  }

  @Test
  void closingTheDecoratorClosesTheGateway() {
    var closed = new AtomicInteger();
    class Closing implements NotificationGateway, AutoCloseable {
      @Override
      public Attempt send(ConfigRuleNotification notification, Instant sentAt) {
        return new Attempt(Outcome.SENT, "SENT");
      }

      @Override
      public void close() {
        closed.incrementAndGet();
      }
    }
    wrap(new Closing(), Duration.ofSeconds(2), 3).close();
    assertThat(closed).hasValue(1);
  }
}
