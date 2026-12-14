package ec.gob.sumak.messaging;

import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.trace.SpanKind;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;

/**
 * Sends a stored outbox payload to one topic, keyed by the event key. Synchronous send: it returns
 * only after the broker acknowledged (acks=all, idempotent producer). The W3C {@code traceparent}
 * travels as a record header, never in the payload. Request and delivery timeouts bound every
 * attempt; retry is the relay's persisted backoff.
 */
public final class OutboxKafkaSender<M extends LeasedEvent> {
  private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(4);

  private final Logger log;
  private final KafkaTracing tracing;
  private final String topic;
  private final Set<String> eventTypes;
  private final Function<Exception, RuntimeException> notAcknowledged;

  /**
   * @param log logger of the owning publisher
   * @param eventTypes the only event types that have this topic
   * @param notAcknowledged builds the publication exception of the owning service
   */
  public OutboxKafkaSender(
      Logger log,
      KafkaTracing tracing,
      String topic,
      Set<String> eventTypes,
      Function<Exception, RuntimeException> notAcknowledged) {
    this.log = log;
    this.tracing = tracing;
    this.topic = topic;
    this.eventTypes = Set.copyOf(eventTypes);
    this.notAcknowledged = notAcknowledged;
  }

  /** The producer used by the relay. */
  public static Producer<String, String> producer(String bootstrapServers) {
    return KafkaProducers.acknowledged(
        bootstrapServers, DELIVERY_TIMEOUT, Map.of(ProducerConfig.LINGER_MS_CONFIG, 0));
  }

  public void publish(Producer<String, String> producer, M message) {
    if (!eventTypes.contains(message.eventType())) {
      throw failed(message, new IllegalStateException("no topic for this event type"));
    }
    long started = System.nanoTime();
    var span = tracing.starter().start("kafka_publish", SpanKind.PRODUCER, null);
    span.setAttribute("messaging.system", "kafka");
    span.setAttribute("messaging.destination.name", topic);
    span.setAttribute("messaging.operation", "publish");
    try (var current = span.makeCurrent();
        var mdc = tracing.mdc().apply(span)) {
      var record = new ProducerRecord<>(topic, message.key().toString(), message.payload());
      tracing
          .injector()
          .accept(
              (name, value) -> record.headers().add(name, value.getBytes(StandardCharsets.UTF_8)));
      String correlationId = CorrelationId.current();
      if (correlationId != null) {
        record.headers().add(CorrelationId.HEADER, correlationId.getBytes(StandardCharsets.UTF_8));
      }
      producer.send(record).get(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
      log.atDebug()
          .addKeyValue("operation", "kafka_publish")
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
          .log("outbox event {} acknowledged by the broker", message.eventId());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      KafkaTracing.fail(span, interrupted);
      throw failed(message, interrupted);
    } catch (ExecutionException | TimeoutException | KafkaException failure) {
      KafkaTracing.fail(span, failure);
      throw failed(message, failure);
    } finally {
      span.end();
    }
  }

  public void close(Producer<String, String> producer) {
    producer.close(DELIVERY_TIMEOUT);
    log.atInfo().addKeyValue("operation", "kafka_close").log("Kafka producer closed");
  }

  private RuntimeException failed(M message, Exception cause) {
    log.atWarn()
        .addKeyValue("operation", "kafka_publish")
        .addKeyValue("error_code", "KAFKA_NOT_ACKNOWLEDGED")
        .log(
            "outbox event {} not acknowledged (attempt {}): {}",
            message.eventId(),
            message.attempts() + 1,
            cause.getClass().getSimpleName());
    return notAcknowledged.apply(cause);
  }
}
