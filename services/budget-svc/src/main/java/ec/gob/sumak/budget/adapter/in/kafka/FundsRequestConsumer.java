package ec.gob.sumak.budget.adapter.in.kafka;

import ec.gob.sumak.messaging.CommittingKafkaConsumer;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Poll loop of the funds saga; an offset commits only after the decision or the dead letter. */
final class FundsRequestConsumer extends CommittingKafkaConsumer {
  private static final Logger LOG = LoggerFactory.getLogger(FundsRequestConsumer.class);

  FundsRequestConsumer(
      Consumer<String, byte[]> consumer,
      FundsRequestProcessor processor,
      String topic,
      Duration pauseDuration,
      Clock clock) {
    super(
        consumer,
        record -> processor.process(record) == FundsRequestProcessor.Decision.PAUSE_PARTITION,
        new Settings(
            LOG,
            List.of(topic),
            pauseDuration,
            clock,
            "funds-request-consumer",
            "Funds saga consumer started topic=" + topic));
  }
}
