package ec.gob.sumak.messaging;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import org.apache.kafka.clients.producer.Producer;
import org.slf4j.Logger;

/**
 * Publishes stored outbox events to the Kafka topic of their event type. It owns the producer, the
 * start-up guard on the bootstrap servers and the routing table; the owning service supplies only
 * its logger, tracing hooks, topic map and the exception it throws (SCRUM-366).
 */
public final class TopicRoutedPublisher<M extends LeasedEvent> implements AutoCloseable {
  private final Logger log;
  private final Producer<String, String> producer;
  private final Map<String, OutboxKafkaSender<M>> senders;
  private final BiFunction<String, Exception, RuntimeException> failure;

  /**
   * @param topicByEventType event type to topic; an unmapped type is rejected at publish time
   * @param failure builds the owning service's publication exception from a message and a cause
   */
  public TopicRoutedPublisher(
      Logger log,
      String bootstrapServers,
      KafkaTracing tracing,
      Map<String, String> topicByEventType,
      BiFunction<String, Exception, RuntimeException> failure) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      log.atError()
          .addKeyValue("operation", "kafka_start")
          .addKeyValue("error_code", "OUTBOX_BOOTSTRAP_MISSING")
          .log("outbox relay is enabled without Kafka bootstrap servers");
      throw new IllegalArgumentException("Kafka bootstrap servers are required by the relay");
    }
    if (topicByEventType.isEmpty()) {
      throw new IllegalArgumentException("at least one event type needs a topic");
    }
    this.log = log;
    this.failure = failure;
    log.atInfo()
        .addKeyValue("operation", "kafka_start")
        .log("Kafka producer configured for {} topics", topicByEventType.size());
    this.producer = OutboxKafkaSender.producer(bootstrapServers);
    var built = new HashMap<String, OutboxKafkaSender<M>>();
    topicByEventType.forEach(
        (eventType, topic) ->
            built.put(
                eventType,
                new OutboxKafkaSender<>(
                    log,
                    tracing,
                    topic,
                    Set.of(eventType),
                    cause -> failure.apply("event was not acknowledged", cause))));
    this.senders = Map.copyOf(built);
  }

  public void publish(M message) {
    var sender = senders.get(message.eventType());
    if (sender == null) {
      log.atWarn()
          .addKeyValue("operation", "kafka_publish")
          .addKeyValue("error_code", "KAFKA_NO_TOPIC")
          .log("no topic for event type {}", message.eventType());
      throw failure.apply(
          "no topic for this event type", new IllegalStateException(message.eventType()));
    }
    sender.publish(producer, message);
  }

  @Override
  public void close() {
    senders.values().iterator().next().close(producer);
  }
}
