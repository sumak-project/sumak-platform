package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.application.port.EventPublicationException;
import ec.gob.sumak.config.application.port.EventPublisher;
import ec.gob.sumak.config.application.port.OutboxMessage;
import ec.gob.sumak.config.application.port.OutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OutboxRelayServiceTest {

  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00.123456789Z");
  private static final Instant NOW_MICROS = Instant.parse("2026-06-01T12:00:00.123456Z");
  private static final Duration LEASE = Duration.ofMinutes(2);
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  @Test
  void acknowledgedEventsAreMarkedPublishedOnlyAfterTheAcknowledgement() {
    var first = message(0);
    var second = message(3);
    var store = new RecordingStore(first, second);
    EventPublisher publisher = message -> store.calls.add("send " + message.eventId());

    assertThat(relay(store, publisher).relayBatch()).isEqualTo(2);

    assertThat(store.calls)
        .containsExactly(
            "send " + first.eventId(),
            "published " + first.eventId() + " " + NOW,
            "send " + second.eventId(),
            "published " + second.eventId() + " " + NOW);
  }

  @Test
  void failedEventIsRescheduledNotPublishedAndTheBatchContinues() {
    var first = message(0);
    var failing = message(2);
    var last = message(0);
    var store = new RecordingStore(first, failing, last);

    var published = relay(store, failingFor(Set.of(failing.eventId()))).relayBatch();

    assertThat(published).isEqualTo(2);
    assertThat(store.calls)
        .containsExactly(
            "published " + first.eventId() + " " + NOW,
            "rescheduled " + failing.eventId() + " " + NOW.plusSeconds(4),
            "published " + last.eventId() + " " + NOW);
  }

  @Test
  void everyFailureIsRescheduledWithItsOwnDelay() {
    var fresh = message(0);
    var old = message(1_000);
    var store = new RecordingStore(fresh, old);

    assertThat(relay(store, failingFor(Set.of(fresh.eventId(), old.eventId()))).relayBatch())
        .isZero();

    assertThat(store.calls)
        .containsExactly(
            "rescheduled " + fresh.eventId() + " " + NOW.plusSeconds(1),
            "rescheduled " + old.eventId() + " " + NOW.plusSeconds(60));
  }

  @ParameterizedTest(name = "{0} prior attempts: {1} s")
  @CsvSource({
    "-1, 1",
    "0, 1",
    "1, 2",
    "2, 4",
    "3, 8",
    "4, 16",
    "5, 32",
    "6, 60",
    "7, 60",
    "63, 60",
    "64, 60",
    "2147483647, 60"
  })
  void delayDoublesFromOneSecondUpToOneMinute(int attempts, long seconds) {
    assertThat(OutboxRelayService.delay(attempts)).isEqualTo(Duration.ofSeconds(seconds));
  }

  @Test
  void leasesOneBatchWithAMicrosecondLeaseWindow() {
    var store = new RecordingStore();

    assertThat(relay(store, message -> {}).relayBatch()).isZero();

    assertThat(store.leases).containsExactly("7 " + NOW_MICROS + " " + NOW_MICROS.plus(LEASE));
    assertThat(store.calls).isEmpty();
  }

  @Test
  void nonPositiveBatchOrLeaseIsRejected() {
    var store = new RecordingStore();
    EventPublisher publisher = message -> {};

    assertThatThrownBy(() -> new OutboxRelayService(store, publisher, CLOCK, 0, LEASE))
        .isInstanceOf(IllegalArgumentException.class);
    for (var lease : List.of(Duration.ZERO, Duration.ofSeconds(-1))) {
      assertThatThrownBy(() -> new OutboxRelayService(store, publisher, CLOCK, 1, lease))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  private static OutboxRelayService relay(OutboxStore store, EventPublisher publisher) {
    return new OutboxRelayService(store, publisher, CLOCK, 7, LEASE);
  }

  private static EventPublisher failingFor(Set<UUID> eventIds) {
    return message -> {
      if (eventIds.contains(message.eventId())) {
        throw new EventPublicationException("synthetic", new IllegalStateException());
      }
    };
  }

  private static OutboxMessage message(int attempts) {
    return new OutboxMessage(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "ConfigurationRulePublished",
        "{}",
        attempts,
        NOW_MICROS.plus(LEASE));
  }

  private static final class RecordingStore implements OutboxStore {
    private final List<OutboxMessage> due;
    private final List<String> leases = new ArrayList<>();
    private final List<String> calls = new ArrayList<>();

    private RecordingStore(OutboxMessage... due) {
      this.due = List.of(due);
    }

    @Override
    public List<OutboxMessage> lease(int limit, Instant now, Instant leaseUntil) {
      leases.add(limit + " " + now + " " + leaseUntil);
      return due;
    }

    @Override
    public void markPublished(OutboxMessage message, Instant publishedAt) {
      calls.add("published " + message.eventId() + " " + publishedAt);
    }

    @Override
    public void reschedule(OutboxMessage message, Instant nextAttemptAt) {
      calls.add("rescheduled " + message.eventId() + " " + nextAttemptAt);
    }
  }
}
