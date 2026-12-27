package ec.gob.sumak.budget.query.kafka;

import ec.gob.sumak.messaging.CommittingKafkaConsumer;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Poll loop of the read model; an offset commits only after the projection or the dead letter. */
final class BudgetPublishedConsumer extends CommittingKafkaConsumer {
  private static final Logger LOG = LoggerFactory.getLogger(BudgetPublishedConsumer.class);

  BudgetPublishedConsumer(
      Consumer<String, byte[]> consumer,
      BudgetPublishedProcessor processor,
      String topic,
      Duration pauseDuration,
      Clock clock) {
    super(
        consumer,
        record -> processor.process(record) == BudgetPublishedProcessor.Decision.PAUSE_PARTITION,
        new Settings(
            LOG,
            List.of(topic),
            pauseDuration,
            clock,
            "budget-published-consumer",
            "Read-model consumer started topic=" + topic));
  }
}
