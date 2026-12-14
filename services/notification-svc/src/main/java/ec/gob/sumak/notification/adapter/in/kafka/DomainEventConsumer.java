package ec.gob.sumak.notification.adapter.in.kafka;

import ec.gob.sumak.messaging.CommittingKafkaConsumer;
import ec.gob.sumak.notification.adapter.in.kafka.DomainEventRecordProcessor.Decision;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Poll loop of the domain-event consumer. Auto-commit is off: the offset of a record is committed
 * synchronously only after the processor reports that its database transaction committed (or that
 * it was quarantined). A record that cannot proceed pauses its partition, seeks back to it and is
 * tried again after {@code pauseDuration}; later records of that partition are never skipped.
 */
public final class DomainEventConsumer extends CommittingKafkaConsumer {
  private static final Logger LOG = LoggerFactory.getLogger(DomainEventConsumer.class);

  DomainEventConsumer(
      Consumer<String, byte[]> consumer,
      DomainEventRecordProcessor processor,
      List<String> topics,
      Duration pauseDuration,
      Clock clock) {
    super(
        consumer,
        record -> processor.process(record) == Decision.PAUSE_PARTITION,
        new Settings(
            LOG,
            topics,
            pauseDuration,
            clock,
            "notification-event-consumer",
            "Consumer started topics=" + topics.size()));
  }
}
