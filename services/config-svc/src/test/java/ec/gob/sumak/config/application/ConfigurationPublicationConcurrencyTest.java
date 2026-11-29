package ec.gob.sumak.config.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ec.gob.sumak.config.adapter.out.InMemoryConfigurationPublicationStore;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationRuleStatus;
import ec.gob.sumak.config.domain.ParameterValue;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class ConfigurationPublicationConcurrencyTest {
  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");
  private static final String RULE_KEY = "voting.registration-window";

  @Test
  void concurrentPublicationsWithSameExpectedVersionAllowExactlyOneWriter() throws Exception {
    var store = new InMemoryConfigurationPublicationStore();
    var service = service(store);
    var start = new CountDownLatch(1);
    var first = command("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", 0);
    var second = command("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", 0);

    try (var executor = Executors.newFixedThreadPool(2)) {
      List<Future<Object>> attempts =
          List.of(
              executor.submit(() -> publishAfter(start, service, first)),
              executor.submit(() -> publishAfter(start, service, second)));
      start.countDown();
      var outcomes = List.of(attempts.get(0).get(), attempts.get(1).get());

      assertEquals(
          1,
          outcomes.stream().filter(StaleConfigurationVersionException.class::isInstance).count());
      assertEquals(
          1, outcomes.stream().filter(result -> !(result instanceof RuntimeException)).count());
    }

    assertEquals(1, store.history(RULE_KEY).size());
    assertEquals(1, store.outboxEvents().size());
    assertEquals(1, store.current(RULE_KEY).orElseThrow().version());
  }

  @Test
  void repeatedCommandIsIdempotentButDifferentPayloadWithSameCommandIdConflicts() {
    var store = new InMemoryConfigurationPublicationStore();
    var service = service(store);
    var command = command("cccccccc-cccc-cccc-cccc-cccccccccccc", 0);

    var first = service.publish(command);
    var replay = service.publish(command);

    assertEquals(first, replay);
    assertEquals(1, store.history(RULE_KEY).size());
    assertEquals(1, store.outboxEvents().size());
    assertThrows(
        IdempotencyConflictException.class,
        () ->
            service.publish(
                new PublishConfigurationRuleCommand(
                    command.commandId(),
                    command.actorRef(),
                    UUID.randomUUID(),
                    RULE_KEY,
                    1,
                    command.value(),
                    NOW.plusSeconds(60))));
  }

  @Test
  void nextPublicationSupersedesCurrentRevisionAndKeepsImmutableHistoryAndOrderedOutbox() {
    var store = new InMemoryConfigurationPublicationStore();
    var service = service(store);
    var first = service.publish(command("dddddddd-dddd-dddd-dddd-dddddddddddd", 0));
    var second = service.publish(command("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee", 1));

    var history = store.history(RULE_KEY);
    assertEquals(
        List.of(ConfigurationRuleStatus.SUPERSEDED, ConfigurationRuleStatus.PUBLISHED),
        history.stream().map(revision -> revision.status()).toList());
    assertEquals(List.of(1L, 2L), history.stream().map(revision -> revision.version()).toList());
    assertEquals(second, store.current(RULE_KEY).orElseThrow());
    assertEquals(first.revisionId(), store.outboxEvents().get(0).revisionId());
    assertEquals(second.revisionId(), store.outboxEvents().get(1).revisionId());
    assertEquals(
        List.of(1L, 2L), store.outboxEvents().stream().map(event -> event.version()).toList());
  }

  private static Object publishAfter(
      CountDownLatch start,
      PublishConfigurationRuleService service,
      PublishConfigurationRuleCommand command)
      throws InterruptedException {
    start.await();
    try {
      return service.publish(command);
    } catch (StaleConfigurationVersionException exception) {
      return assertInstanceOf(StaleConfigurationVersionException.class, exception);
    }
  }

  private static PublishConfigurationRuleService service(
      InMemoryConfigurationPublicationStore store) {
    return new PublishConfigurationRuleService(store, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static PublishConfigurationRuleCommand command(String commandId, long expectedVersion) {
    return new PublishConfigurationRuleCommand(
        UUID.fromString(commandId),
        ACTOR,
        UUID.randomUUID(),
        RULE_KEY,
        expectedVersion,
        new ParameterValue.IntegerValue(30),
        NOW.plusSeconds(30 + expectedVersion));
  }
}
