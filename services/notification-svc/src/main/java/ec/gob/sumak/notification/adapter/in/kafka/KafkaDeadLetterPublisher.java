package ec.gob.sumak.notification.adapter.in.kafka;

import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import java.time.Clock;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Idempotent, acks=all producer for the dead-letter topic with a hard delivery bound. */
final class KafkaDeadLetterPublisher implements DeadLetterPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaDeadLetterPublisher.class);
  private static final String CONSUMER = "notification-svc";

  private final KafkaDeadLetterSender sender;

  KafkaDeadLetterPublisher(String bootstrapServers, String topic, Clock clock) {
    this.sender =
        KafkaDeadLetterSender.connect(
            bootstrapServers, new KafkaDeadLetterSender.Origin(LOG, CONSUMER, topic, clock));
  }

  KafkaDeadLetterPublisher(Producer<String, String> producer, String topic, Clock clock) {
    this.sender =
        new KafkaDeadLetterSender(
            producer, new KafkaDeadLetterSender.Origin(LOG, CONSUMER, topic, clock));
  }

  @Override
  public void publish(DeadLetter deadLetter) throws DeadLetterException {
    try {
      sender.send(deadLetter);
    } catch (KafkaDeadLetterSender.UnconfirmedException unconfirmed) {
      throw new DeadLetterException(unconfirmed.getCause());
    }
  }

  @Override
  public void close() {
    sender.close();
  }
}
