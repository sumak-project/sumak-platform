package ec.gob.sumak.identity.infrastructure.messaging;

import ec.gob.sumak.identity.application.port.EventPublicationException;
import ec.gob.sumak.identity.application.port.EventPublisher;
import ec.gob.sumak.identity.application.port.OutboxMessage;
import ec.gob.sumak.identity.infrastructure.telemetry.OutboxDeliveryLog;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Sends the stored payload to its topic of {@code contracts/events/identity-v1.asyncapi.yaml}. */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);
  static final Map<String, String> TOPICS =
      Map.of(
          "IdentityLinked", "sumak.identity.identity-linked.v1",
          "RoleAssignmentChanged", "sumak.identity.role-assignment-changed.v1",
          "AccountSuspended", "sumak.identity.account-suspended.v1");
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(4);

  private final Producer<String, String> producer;

  public KafkaEventPublisher(String bootstrapServers) {
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      throw new IllegalArgumentException("Kafka bootstrap servers are required by the relay");
    }
    producer =
        new KafkaProducer<>(
            Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                bootstrapServers,
                ProducerConfig.ACKS_CONFIG,
                "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
                true,
                ProducerConfig.LINGER_MS_CONFIG,
                0,
                ProducerConfig.MAX_BLOCK_MS_CONFIG,
                (int) REQUEST_TIMEOUT.toMillis(),
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,
                (int) REQUEST_TIMEOUT.toMillis(),
                ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,
                (int) DELIVERY_TIMEOUT.toMillis()),
            new StringSerializer(),
            new StringSerializer());
  }

  @Override
  public void publish(OutboxMessage message) {
    var topic = TOPICS.get(message.eventType());
    if (topic == null) {
      throw failed(new IllegalStateException("no topic for this event type"));
    }
    try {
      producer
          .send(new ProducerRecord<>(topic, message.key().toString(), message.payload()))
          .get(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
      LOG.atDebug()
          .addKeyValue("operation", "identity.outbox.publish")
          .log("event acknowledged by the broker on topic {}", topic);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw failed(interrupted);
    } catch (ExecutionException | TimeoutException | KafkaException failure) {
      throw failed(failure);
    }
  }

  @Override
  public void close() {
    producer.close(DELIVERY_TIMEOUT);
  }

  private static EventPublicationException failed(Exception cause) {
    OutboxDeliveryLog.notAcknowledged(cause.getClass());
    return new EventPublicationException("event was not acknowledged", cause);
  }
}
