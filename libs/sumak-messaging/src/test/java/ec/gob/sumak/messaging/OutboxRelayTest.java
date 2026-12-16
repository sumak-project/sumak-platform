package ec.gob.sumak.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class OutboxRelayTest {
  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

  /** Stand-in for the publication exception of a service. */
  private static final class NotAcknowledged extends RuntimeException {
    private static final long serialVersionUID = 1L;
  }

  private static final class FakeStore implements RelayStore<TestEvent> {
    private final List<TestEvent> due = new ArrayList<>();
    private final List<TestEvent> published = new ArrayList<>();
    private final List<Instant> nextAttempts = new ArrayList<>();

    @Override
    public List<TestEvent> lease(int limit, Instant now, Instant leaseUntil) {
      return due.stream().limit(limit).toList();
    }

    @Override
    public void markPublished(TestEvent message, Instant publishedAt) {
      published.add(message);
    }

    @Override
    public void reschedule(TestEvent message, Instant nextAttemptAt) {
      nextAttempts.add(nextAttemptAt);
    }
  }

  private final FakeStore store = new FakeStore();

  private OutboxRelay<TestEvent> relay(Consumer<TestEvent> publisher, int size, Duration lease) {
    return new OutboxRelay<>(
        LoggerFactory.getLogger(OutboxRelayTest.class),
        store,
        publisher,
        NotAcknowledged.class,
        Clock.fixed(NOW, ZoneOffset.UTC),
        new OutboxRelay.Batch(size, lease));
  }

  @Test
  void marksOnlyAcknowledgedEventsAndReschedulesTheRest() {
    var good = TestEvent.of("A", 0);
    var bad = TestEvent.of("B", 3);
    store.due.addAll(List.of(good, bad));
    var relay =
        relay(
            event -> {
              if (event == bad) {
                throw new NotAcknowledged();
              }
            },
            10,
            Duration.ofSeconds(30));

    assertThat(relay.relayBatch()).isEqualTo(1);
    assertThat(store.published).containsExactly(good);
    assertThat(store.nextAttempts).containsExactly(NOW.plusSeconds(8));
  }

  @Test
  void anEmptyBatchPublishesNothing() {
    assertThat(relay(event -> {}, 1, Duration.ofSeconds(1)).relayBatch()).isZero();
  }

  @Test
  void anUnexpectedFailurePropagatesAndLeavesTheEventLeased() {
    store.due.add(TestEvent.of("A", 0));
    var relay =
        relay(
            event -> {
              throw new IllegalStateException("boom");
            },
            1,
            Duration.ofSeconds(1));

    assertThatThrownBy(relay::relayBatch).isInstanceOf(IllegalStateException.class);
    assertThat(store.published).isEmpty();
    assertThat(store.nextAttempts).isEmpty();
  }

  @Test
  void rejectsANonPositiveBatchOrLease() {
    Consumer<TestEvent> publisher = event -> {};
    var oneSecond = Duration.ofSeconds(1);
    assertThatThrownBy(() -> relay(publisher, 0, oneSecond))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> relay(publisher, 1, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theDelayDoublesAndIsCapped() {
    assertThat(OutboxRelay.delay(-1)).isEqualTo(Duration.ofSeconds(1));
    assertThat(OutboxRelay.delay(3)).isEqualTo(Duration.ofSeconds(8));
    assertThat(OutboxRelay.delay(40)).isEqualTo(Duration.ofMinutes(1));
  }
}
