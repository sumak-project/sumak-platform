package ec.gob.sumak.incident.adapter.in.kafka;

import ec.gob.sumak.messaging.CommittingKafkaConsumer;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Poll loop of the geo-svc answers. */
final class LocationResultConsumer extends CommittingKafkaConsumer {
  private static final Logger LOG = LoggerFactory.getLogger(LocationResultConsumer.class);

  LocationResultConsumer(
      Consumer<String, byte[]> consumer,
      LocationResultProcessor processor,
      List<String> topics,
      Duration pauseDuration,
      Clock clock) {
    super(
        consumer,
        record -> processor.process(record) == LocationResultProcessor.Decision.PAUSE_PARTITION,
        new Settings(
            LOG,
            topics,
            pauseDuration,
            clock,
            "incident-location-consumer",
            "Consumer started topics=" + topics.size()));
  }
}
