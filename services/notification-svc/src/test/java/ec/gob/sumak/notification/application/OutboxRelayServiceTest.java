package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.notification.application.port.EventPublicationException;
import ec.gob.sumak.notification.application.port.EventPublisher;
import ec.gob.sumak.notification.application.port.OutboxMessage;
import ec.gob.sumak.notification.application.port.OutboxStore;
import ec.gob.sumak.notification.logging.LogCapture;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OutboxRelayServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-06T10:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  /** Records every store call in order, so the test can prove "mark only after ack". */
  private static final class RecordingStore implements OutboxStore {
    final List<OutboxMessage> pending = new ArrayList<>();
    final List<String> calls = new ArrayList<>();
    Instant rescheduledTo;

    @Override
    public List<OutboxMessage> lease(int limit, Instant now, Instant leaseUntil) {
      calls.add("lease");
      return List.copyOf(pending);
    }

    @Override
    public void markPublished(OutboxMessage message, Instant publishedAt) {
      calls.add("mark");
    }

    @Override
    public void reschedule(OutboxMessage message, Instant nextAttemptAt) {
      calls.add("reschedule");
      rescheduledTo = nextAttemptAt;
    }
  }

  private static OutboxMessage message(int attempts) {
    return new OutboxMessage(
        UUID.randomUUID(), UUID.randomUUID(), "NotificationCreated", "{}", attempts, NOW);
  }

  @Test
  void marksPublishedOnlyAfterTheBrokerAcknowledged() {
    var store = new RecordingStore();
    store.pending.add(message(0));
    EventPublisher publisher = m -> store.calls.add("publish");

    int published =
        new OutboxRelayService(store, publisher, CLOCK, 10, Duration.ofMinutes(2)).relayBatch();

    assertThat(published).isEqualTo(1);
    assertThat(store.calls).containsExactly("lease", "publish", "mark");
  }

  @Test
  void failureKeepsTheEventPendingWithCappedExponentialBackoff() {
    var store = new RecordingStore();
    store.pending.add(message(2));
    EventPublisher failing =
        m -> {
          store.calls.add("publish");
          throw new EventPublicationException("no ack", null);
        };

    try (var logs = new LogCapture()) {
      int published =
          new OutboxRelayService(store, failing, CLOCK, 10, Duration.ofMinutes(2)).relayBatch();

      assertThat(published).isZero();
      assertThat(store.calls).containsExactly("lease", "publish", "reschedule");
      assertThat(store.rescheduledTo).isEqualTo(NOW.plusSeconds(4));
      assertThat(logs.output()).contains("EVENT_NOT_ACKNOWLEDGED").doesNotContain("{}");
    }
  }

  @Test
  void delayDoublesFromOneSecondAndIsCappedAtOneMinute() {
    assertThat(OutboxRelayService.delay(0)).isEqualTo(Duration.ofSeconds(1));
    assertThat(OutboxRelayService.delay(3)).isEqualTo(Duration.ofSeconds(8));
    assertThat(OutboxRelayService.delay(6)).isEqualTo(Duration.ofSeconds(60));
    assertThat(OutboxRelayService.delay(40)).isEqualTo(Duration.ofSeconds(60));
  }
}
