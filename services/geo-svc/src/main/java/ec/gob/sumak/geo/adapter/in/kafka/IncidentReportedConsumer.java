package ec.gob.sumak.geo.adapter.in.kafka;

import ec.gob.sumak.messaging.CommittingKafkaConsumer;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Poll loop; an offset is committed only after the database transaction or the dead letter. */
public final class IncidentReportedConsumer extends CommittingKafkaConsumer {
  private static final Logger LOG = LoggerFactory.getLogger(IncidentReportedConsumer.class);

  IncidentReportedConsumer(
      Consumer<String, byte[]> consumer,
      IncidentReportedProcessor processor,
      String topic,
      Duration pauseDuration,
      Clock clock) {
    super(
        consumer,
        record -> processor.process(record) == IncidentReportedProcessor.Decision.PAUSE_PARTITION,
        new Settings(
            LOG,
            List.of(topic),
            pauseDuration,
            clock,
            "incident-reported-consumer",
            "Consumer started topic=" + topic));
  }
}
