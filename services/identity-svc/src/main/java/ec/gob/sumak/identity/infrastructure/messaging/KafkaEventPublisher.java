package ec.gob.sumak.identity.infrastructure.messaging;

import ec.gob.sumak.identity.application.port.EventPublicationException;
import ec.gob.sumak.identity.application.port.EventPublisher;
import ec.gob.sumak.identity.application.port.OutboxMessage;
import ec.gob.sumak.identity.infrastructure.telemetry.OutboxDeliveryLog;
import ec.gob.sumak.identity.infrastructure.telemetry.Spans;
import ec.gob.sumak.logging.CorrelationId;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletionException;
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

/** Sends the stored envelope to the contract channel of the AsyncAPI package (ADR-0011). */
public final class KafkaEventPublisher implements EventPublisher, AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(KafkaEventPublisher.class);

  /**
   * The three identity facts share the contract channel {@code
   * {environment}.sumak.identity.restricted.v1}.
   */
  static final Set<String> EVENT_TYPES =
      Set.of("IdentityLinked", "RoleAssignmentChanged", "AccountSuspended");

  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(4);

  private final Producer<String, String> producer;
  private final OpenTelemetry telemetry;
  private final String topic;

  /** Channel {@code {environment}.sumak.identity.restricted.v1} of kafka.asyncapi.json. */
  static String identityTopic(String environment) {
    if (!Set.of("dev", "qa", "prod").contains(environment)) {
      throw new IllegalArgumentException("environment must be dev, qa or prod");
    }
    return environment + ".sumak.identity.restricted.v1";
  }

  public KafkaEventPublisher(String bootstrapServers) {
    this(bootstrapServers, OpenTelemetry.noop(), "dev");
  }

  public KafkaEventPublisher(String bootstrapServers, OpenTelemetry telemetry, String environment) {
    this.topic = identityTopic(environment);
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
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

  /** For tests with a mock producer. */
  KafkaEventPublisher(
      Producer<String, String> producer, OpenTelemetry telemetry, String environment) {
    this.topic = identityTopic(environment);
    this.producer = Objects.requireNonNull(producer, "producer");
    this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
  }

  @Override
  public void publish(OutboxMessage message) {
    if (!EVENT_TYPES.contains(message.eventType())) {
      throw failed(new IllegalStateException("no topic for this event type"));
    }
    try {
      // PRODUCER span; W3C traceparent travels as a record header, never inside the payload.
      Spans.run(
          telemetry,
          topic + " publish",
          SpanKind.PRODUCER,
          Attributes.builder()
              .put("messaging.system", "kafka")
              .put("messaging.destination.name", topic)
              .put("messaging.operation", "publish")
              .build(),
          () -> send(topic, message));
      LOG.atDebug()
          .addKeyValue("operation", "identity.outbox.publish")
          .log("event acknowledged by the broker on topic {}", topic);
    } catch (CompletionException wrapped) {
      Throwable cause = wrapped.getCause();
      if (cause instanceof InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        throw failed(interrupted);
      }
      throw failed(cause instanceof Exception e ? e : wrapped);
    } catch (KafkaException failure) {
      throw failed(failure);
    }
  }

  private Void send(String topic, OutboxMessage message) {
    var record = new ProducerRecord<>(topic, message.key().toString(), message.payload());
    telemetry
        .getPropagators()
        .getTextMapPropagator()
        .inject(
            Context.current(),
            record.headers(),
            (headers, key, value) -> headers.add(key, value.getBytes(StandardCharsets.UTF_8)));
    String correlationId = CorrelationId.current();
    if (correlationId != null) {
      record.headers().add(CorrelationId.HEADER, correlationId.getBytes(StandardCharsets.UTF_8));
    }
    try {
      producer.send(record).get(DELIVERY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
      return null;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new CompletionException(interrupted);
    } catch (ExecutionException | TimeoutException failure) {
      throw new CompletionException(failure);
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
