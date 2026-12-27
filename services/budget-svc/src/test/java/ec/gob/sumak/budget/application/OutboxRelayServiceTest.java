package ec.gob.sumak.budget.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.budget.application.port.EventPublicationException;
import ec.gob.sumak.budget.application.port.OutboxMessage;
import ec.gob.sumak.budget.application.port.OutboxStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OutboxRelayServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

  @Test
  void onlyAcknowledgedEventsAreMarkedAndTheOthersAreRescheduled() {
    var ok = message();
    var failing = message();
    var published = new ArrayList<OutboxMessage>();
    var rescheduled = new ArrayList<OutboxMessage>();
    OutboxStore store =
        new OutboxStore() {
          @Override
          public List<OutboxMessage> lease(int limit, Instant now, Instant leaseUntil) {
            return List.of(ok, failing);
          }

          @Override
          public void markPublished(OutboxMessage message, Instant publishedAt) {
            published.add(message);
          }

          @Override
          public void reschedule(OutboxMessage message, Instant nextAttemptAt) {
            rescheduled.add(message);
          }
        };
    var relay =
        new OutboxRelayService(
            store,
            message -> {
              if (message == failing) {
                throw new EventPublicationException("no ack", null);
              }
            },
            Clock.fixed(NOW, ZoneOffset.UTC),
            10,
            Duration.ofMinutes(1));

    assertThat(relay.relayBatch()).isEqualTo(1);
    assertThat(published).containsExactly(ok);
    assertThat(rescheduled).containsExactly(failing);
  }

  private static OutboxMessage message() {
    return new OutboxMessage(
        UUID.randomUUID(), UUID.randomUUID(), "BudgetPublished", "{}", 0, NOW.plusSeconds(60));
  }
}
