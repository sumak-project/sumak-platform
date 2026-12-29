package ec.gob.sumak.works.adapter.in.kafka;

import ec.gob.sumak.messaging.CommittingKafkaConsumer;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Poll loop of the funds answers; an offset commits only after the update or the dead letter. */
final class FundsOutcomeConsumer extends CommittingKafkaConsumer {
  private static final Logger LOG = LoggerFactory.getLogger(FundsOutcomeConsumer.class);

  FundsOutcomeConsumer(
      Consumer<String, byte[]> consumer,
      FundsOutcomeProcessor processor,
      List<String> topics,
      Duration pauseDuration,
      Clock clock) {
    super(
        consumer,
        record -> processor.process(record) == FundsOutcomeProcessor.Decision.PAUSE_PARTITION,
        new Settings(
            LOG,
            topics,
            pauseDuration,
            clock,
            "funds-outcome-consumer",
            "Funds outcome consumer started topics=" + topics));
  }
}
