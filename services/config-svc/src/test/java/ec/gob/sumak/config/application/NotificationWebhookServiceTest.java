package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.config.application.port.ConfigRuleNotification;
import ec.gob.sumak.config.application.port.NotificationDeliveryStore;
import ec.gob.sumak.config.application.port.NotificationDeliveryStore.State;
import ec.gob.sumak.config.application.port.NotificationGateway.Attempt;
import ec.gob.sumak.config.application.port.NotificationGateway.Outcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NotificationWebhookServiceTest {

  private static final Instant OCCURRED_AT = Instant.parse("2026-05-01T08:00:00Z");

  private final MutableClock clock = new MutableClock(OCCURRED_AT.plusSeconds(1));
  private final ConfigRuleNotification notification =
      new ConfigRuleNotification(
          UUID.randomUUID(),
          UUID.randomUUID(),
          "SPRINT1_TEST_CHAT",
          "AGE_THRESHOLDS",
          2,
          OCCURRED_AT,
          OCCURRED_AT);
  private final ArrayDeque<ConfigRuleNotification> pending =
      new ArrayDeque<>(List.of(notification));
  private final List<Recorded> recorded = new ArrayList<>();
  private final List<Duration> pauses = new ArrayList<>();
  private final List<ConfigRuleNotification> sent = new ArrayList<>();
  private final ArrayDeque<Attempt> attempts = new ArrayDeque<>();

  @AfterEach
  void clearInterrupt() {
    Thread.interrupted();
  }

  @Test
  void nothingPendingSendsNothing() {
    pending.clear();

    assertThat(service(0.5).deliverNext()).isEmpty();
    assertThat(sent).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"SENT,SENT", "FAILED,FAILED", "UNKNOWN,UNKNOWN"})
  void terminalOutcomesAreRecordedWithoutRetry(Outcome outcome, State state) {
    answers(outcome);

    var delivery = service(0.5).deliverNext().orElseThrow();

    assertThat(delivery.state()).isEqualTo(state);
    assertThat(recorded).containsExactly(new Recorded(state, outcome.name()));
    assertThat(sent).hasSize(1);
    assertThat(pauses).isEmpty();
  }

  @Test
  void retriesTheSameDeliveryUntilItSucceeds() {
    answers(Outcome.RETRY_UNCERTAIN, Outcome.RETRY_NOT_SENT, Outcome.SENT);

    service(0.5).deliverNext();

    assertThat(sent).containsExactly(notification, notification, notification);
    assertThat(pauses).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(8));
    assertThat(recorded).containsExactly(new Recorded(State.SENT, Outcome.SENT.name()));
  }

  @ParameterizedTest
  @CsvSource({"0.0,1600,6400", "0.999999,2400,9600"})
  void backoffIsJitteredByTwentyPercent(double random, long first, long second) {
    answers(Outcome.RETRY_UNCERTAIN, Outcome.RETRY_UNCERTAIN, Outcome.RETRY_UNCERTAIN);

    service(random).deliverNext();

    assertThat(pauses).containsExactly(Duration.ofMillis(first), Duration.ofMillis(second));
  }

  @ParameterizedTest
  @CsvSource({"RETRY_NOT_SENT,FAILED", "RETRY_UNCERTAIN,UNKNOWN"})
  void exhaustionAfterThreeAttemptsFollowsTheLastResponse(Outcome last, State state) {
    answers(Outcome.RETRY_UNCERTAIN, Outcome.RETRY_UNCERTAIN, last);

    var delivery = service(0.5).deliverNext().orElseThrow();

    assertThat(sent).hasSize(3);
    assertThat(delivery.state()).isEqualTo(state);
    assertThat(delivery.reason()).startsWith("ATTEMPTS_EXHAUSTED:");
    assertThat(recorded).containsExactly(new Recorded(state, "ATTEMPTS_EXHAUSTED:" + last.name()));
  }

  @Test
  void noAttemptStartsAfterTheMaximumAge() {
    clock.now = OCCURRED_AT.plus(Duration.ofMinutes(5)).minusSeconds(1);
    answers(Outcome.RETRY_UNCERTAIN);

    var delivery = service(0.5).deliverNext().orElseThrow();

    assertThat(sent).hasSize(1);
    assertThat(delivery.state()).isEqualTo(State.UNKNOWN);
    assertThat(delivery.reason()).startsWith("MAX_AGE_EXCEEDED:");
    assertThat(recorded)
        .containsExactly(
            new Recorded(State.UNKNOWN, "MAX_AGE_EXCEEDED:" + Outcome.RETRY_UNCERTAIN.name()));
  }

  @Test
  void anInterruptedBackoffStopsAndKeepsTheInterrupt() {
    answers(Outcome.RETRY_NOT_SENT);
    var service =
        new NotificationWebhookService(
            store(),
            (message, sentAt) -> attempts.remove(),
            clock,
            delay -> {
              throw new InterruptedException();
            },
            () -> 0.5);

    var delivery = service.deliverNext().orElseThrow();

    assertThat(delivery.state()).isEqualTo(State.FAILED);
    assertThat(delivery.reason()).startsWith("INTERRUPTED:");
    assertThat(recorded)
        .containsExactly(
            new Recorded(State.FAILED, "INTERRUPTED:" + Outcome.RETRY_NOT_SENT.name()));
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
  }

  private void answers(Outcome... outcomes) {
    for (var outcome : outcomes) {
      attempts.add(new Attempt(outcome, outcome.name()));
    }
  }

  private NotificationWebhookService service(double random) {
    return new NotificationWebhookService(
        store(),
        (message, sentAt) -> {
          sent.add(message);
          return attempts.remove();
        },
        clock,
        delay -> {
          pauses.add(delay);
          clock.now = clock.now.plus(delay);
        },
        () -> random);
  }

  private NotificationDeliveryStore store() {
    return new NotificationDeliveryStore() {
      @Override
      public Optional<ConfigRuleNotification> claimNext(Instant now, Instant occurredAfter) {
        assertThat(occurredAfter).isEqualTo(now.minus(Duration.ofMinutes(5)));
        return Optional.ofNullable(pending.poll());
      }

      @Override
      public void record(ConfigRuleNotification claimed, State state, String terminalReasonCode) {
        recorded.add(new Recorded(state, terminalReasonCode));
      }
    };
  }

  private record Recorded(State state, String terminalReasonCode) {}

  private static final class MutableClock extends Clock {
    private Instant now;

    private MutableClock(Instant now) {
      this.now = now;
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }
}
