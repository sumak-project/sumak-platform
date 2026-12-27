package ec.gob.sumak.budget.query.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.budget.query.ApplyOutcome;
import ec.gob.sumak.budget.query.BudgetPublishedFact;
import ec.gob.sumak.budget.query.EventIntegrityException;
import ec.gob.sumak.budget.query.ProjectionStoreException;
import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.common.KafkaException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class BudgetPublishedProcessorTest {
  private static final UUID VERSION = UUID.fromString("22222222-2222-4222-8222-222222222222");

  private final List<DeadLetter> dead = new ArrayList<>();
  private final List<BudgetPublishedFact> projected = new ArrayList<>();
  private Function<BudgetPublishedFact, ApplyOutcome> projector =
      fact -> {
        projected.add(fact);
        return ApplyOutcome.APPLIED;
      };
  private boolean deadLetterUp = true;

  private BudgetPublishedProcessor processor() {
    return new BudgetPublishedProcessor(
        fact -> projector.apply(fact),
        (record, code) -> {
          if (!deadLetterUp) {
            unreachableBroker().send(new DeadLetter(record, code));
          }
          dead.add(new DeadLetter(record, code));
        },
        QueryTracing.noop());
  }

  /** The real sender over a producer that cannot reach the broker. */
  @SuppressWarnings("unchecked")
  private static KafkaDeadLetterSender unreachableBroker() {
    Producer<String, String> down =
        (Producer<String, String>)
            Proxy.newProxyInstance(
                Producer.class.getClassLoader(),
                new Class<?>[] {Producer.class},
                (proxy, method, args) -> {
                  throw new KafkaException("broker unreachable");
                });
    return new KafkaDeadLetterSender(
        down,
        new KafkaDeadLetterSender.Origin(
            LoggerFactory.getLogger("test"), "test", "dlq", Clock.systemUTC()));
  }

  private static ConsumerRecord<String, byte[]> record(String json) {
    return new ConsumerRecord<>(
        "sumak.budget.budget-published.v1", 0, 7, "key", json.getBytes(StandardCharsets.UTF_8));
  }

  private static String valid() {
    return """
        {"eventId":"11111111-1111-4111-8111-111111111111","occurredAt":"2026-12-01T10:00:00Z",
         "aggregateId":"%s","aggregateVersion":1,"budgetVersionRef":"%s","year":2027,
         "publicationVersion":1,"asOf":"2026-12-01T09:59:00Z"}
        """
        .formatted(VERSION, VERSION);
  }

  @Test
  void aValidFactIsProjectedAndTheOffsetMayCommit() {
    assertThat(processor().process(record(valid())))
        .isEqualTo(BudgetPublishedProcessor.Decision.COMMIT);
    assertThat(projected).hasSize(1);
    assertThat(dead).isEmpty();
  }

  @Test
  void aDuplicateAndAStaleFactAlsoCommit() {
    projector = fact -> ApplyOutcome.DUPLICATE;
    assertThat(processor().process(record(valid())))
        .isEqualTo(BudgetPublishedProcessor.Decision.COMMIT);
    projector = fact -> ApplyOutcome.STALE;
    assertThat(processor().process(record(valid())))
        .isEqualTo(BudgetPublishedProcessor.Decision.COMMIT);
  }

  @Test
  void aMalformedRecordIsQuarantinedWithoutItsPayload() {
    var decision = processor().process(record("{\"eventId\":\"secret-looking-value\"}"));

    assertThat(decision).isEqualTo(BudgetPublishedProcessor.Decision.COMMIT);
    assertThat(dead).hasSize(1);
    assertThat(dead.get(0).errorCode()).isEqualTo("EVENT_MALFORMED");
    assertThat(dead.get(0).toString()).doesNotContain("secret-looking-value");
    assertThat(projected).isEmpty();
  }

  @Test
  void anIntegrityErrorIsQuarantined() {
    projector =
        fact -> {
          throw new EventIntegrityException("changed");
        };
    assertThat(processor().process(record(valid())))
        .isEqualTo(BudgetPublishedProcessor.Decision.COMMIT);
    assertThat(dead.get(0).errorCode()).isEqualTo("EVENT_INTEGRITY");
  }

  @Test
  void aStoreFailurePausesThePartitionInsteadOfSkippingTheRecord() {
    projector =
        fact -> {
          throw new ProjectionStoreException("down", new RuntimeException());
        };
    assertThat(processor().process(record(valid())))
        .isEqualTo(BudgetPublishedProcessor.Decision.PAUSE_PARTITION);
    assertThat(dead).isEmpty();
  }

  @Test
  void anUnconfirmedDeadLetterKeepsTheRecordUncommitted() {
    deadLetterUp = false;
    assertThat(processor().process(record("garbage")))
        .isEqualTo(BudgetPublishedProcessor.Decision.PAUSE_PARTITION);
  }

  @Test
  void theDeadLetterCarriesIdsAndDigestOnly() {
    processor().process(record("garbage"));
    var letter = dead.get(0);
    assertThat(letter.sourceTopic()).isEqualTo("sumak.budget.budget-published.v1");
    assertThat(letter.sourcePartition()).isZero();
    assertThat(letter.sourceOffset()).isEqualTo(7);
    assertThat(letter.digest()).hasSize(64);
  }
}
