package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.adapter.ConfigTelemetry;
import ec.gob.sumak.config.application.port.EventPublicationException;
import ec.gob.sumak.config.application.port.EventPublisher;
import ec.gob.sumak.config.application.port.OutboxMessage;
import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.trace.SpanKind;
import java.nio.charset.StandardCharsets;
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

/** Sends the stored payload to the topic of {@code contracts/events/config-v1.asyncapi.yaml}. */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  static final String TOPIC = "sumak.config.configuration-rule-published.v1";
  private static final String EVENT_TYPE = "ConfigurationRulePublished";
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(4);
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  private final Producer<String, String> producer;
  private final ConfigTelemetry telemetry;

  public KafkaEventPublisher(String bootstrapServers) {
    this(bootstrapServers, ConfigTelemetry.noop());
  }

  public KafkaEventPublisher(String bootstrapServers, ConfigTelemetry telemetry) {
    this.telemetry = telemetry;
    if (bootstrapServers == null || bootstrapServers.isBlank()) {
      throw new IllegalArgumentException("Kafka bootstrap servers are required by the relay");
    }
    LOG.atInfo()
        .addKeyValue("operation", "kafka_start")
        .log("Kafka producer configured for topic {}", TOPIC);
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
    if (!EVENT_TYPE.equals(message.eventType())) {
      throw failed(message, new IllegalStateException("no topic for this event type"));
    }
    long started = System.nanoTime();
    var span = telemetry.start("kafka_publish", SpanKind.PRODUCER, null);
    span.setAttribute("messaging.system", "kafka");
    span.setAttribute("messaging.destination.name", TOPIC);
    span.setAttribute("messaging.operation", "publish");
    try (var current = span.makeCurrent();
        var mdc = telemetry.mdc(span)) {
      var record = new ProducerRecord<>(TOPIC, message.key().toString(), message.payload());
      telemetry.inject(
          (name, value) -> record.headers().add(name, value.getBytes(StandardCharsets.UTF_8)));
      String correlationId = CorrelationId.current();
      if (correlationId != null) {
        record.headers().add(CorrelationId.HEADER, correlationId.getBytes(StandardCharsets.UTF_8));
      }
      producer.send(record).get(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
      LOG.atDebug()
          .addKeyValue("operation", "kafka_publish")
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
          .log("outbox event {} acknowledged by the broker", message.eventId());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      ConfigTelemetry.fail(span, interrupted);
      throw failed(message, interrupted);
    } catch (ExecutionException | TimeoutException | KafkaException failure) {
      ConfigTelemetry.fail(span, failure);
      throw failed(message, failure);
    } finally {
      span.end();
    }
  }

  @Override
  public void close() {
    producer.close(DELIVERY_TIMEOUT);
    LOG.atInfo().addKeyValue("operation", "kafka_close").log("Kafka producer closed");
  }

  private static EventPublicationException failed(OutboxMessage message, Exception cause) {
    LOG.atWarn()
        .addKeyValue("operation", "kafka_publish")
        .addKeyValue("error_code", "KAFKA_NOT_ACKNOWLEDGED")
        .log(
            "outbox event {} not acknowledged (attempt {}): {}",
            message.eventId(),
            message.attempts() + 1,
            cause.getClass().getSimpleName());
    return new EventPublicationException("event was not acknowledged", cause);
  }
}
