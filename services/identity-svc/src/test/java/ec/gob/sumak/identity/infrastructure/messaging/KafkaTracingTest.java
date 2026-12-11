package ec.gob.sumak.identity.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.application.port.EventPublicationException;
import ec.gob.sumak.identity.application.port.OutboxMessage;
import ec.gob.sumak.identity.infrastructure.telemetry.OtlpCapture;
import io.opentelemetry.api.OpenTelemetry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

/** Kafka publish span: PRODUCER kind, traceparent as a header, payload never in the span. */
class KafkaTracingTest {
  private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");

  @Test
  void publishCreatesAProducerSpanAndInjectsTraceparentHeader() throws Exception {
    try (var otlp = new OtlpCapture()) {
      var producer =
          new MockProducer<String, String>(
              true, null, new StringSerializer(), new StringSerializer());
      var publisher = new KafkaEventPublisher(producer, otlp.observability.openTelemetry(), "dev");
      var message =
          new OutboxMessage(
              UUID.randomUUID(),
              UUID.randomUUID(),
              "IdentityLinked",
              "{\"synthetic-payload\":1}",
              0,
              NOW);

      publisher.publish(message);

      var sent = producer.history().getFirst();
      assertThat(sent.topic()).isEqualTo("dev.sumak.identity.restricted.v1");
      assertThat(sent.value()).isEqualTo(message.payload());
      var header = sent.headers().lastHeader("traceparent");
      assertThat(header).isNotNull();
      assertThat(new String(header.value(), StandardCharsets.UTF_8))
          .matches("00-[0-9a-f]{32}-[0-9a-f]{16}-0[1-3]");
      assertThat(otlp.exported())
          .contains("dev.sumak.identity.restricted.v1 publish", "messaging.system", "kafka")
          .doesNotContain("synthetic-payload");
    }
  }

  @Test
  void publishCarriesTheCurrentCorrelationIdAsAHeaderAndLeavesThePayloadUntouched() {
    var producer =
        new MockProducer<String, String>(
            true, null, new StringSerializer(), new StringSerializer());
    var publisher = new KafkaEventPublisher(producer, OpenTelemetry.noop(), "dev");
    var message =
        new OutboxMessage(UUID.randomUUID(), UUID.randomUUID(), "IdentityLinked", "{}", 0, NOW);

    try (var scope = ec.gob.sumak.logging.CorrelationId.open("corr-test-12345678")) {
      publisher.publish(message);
    }

    var sent = producer.history().getFirst();
    var header = sent.headers().lastHeader("x-correlation-id");
    assertThat(header).isNotNull();
    assertThat(new String(header.value(), StandardCharsets.UTF_8)).isEqualTo("corr-test-12345678");
    assertThat(sent.value()).isEqualTo("{}");
  }

  @Test
  void brokerFailureStillSurfacesAsAnEventPublicationException() {
    var producer =
        new MockProducer<String, String>(
            false, null, new StringSerializer(), new StringSerializer());
    var publisher = new KafkaEventPublisher(producer, OpenTelemetry.noop(), "dev");
    var message =
        new OutboxMessage(UUID.randomUUID(), UUID.randomUUID(), "IdentityLinked", "{}", 0, NOW);
    Thread failer =
        new Thread(
            () -> {
              while (producer.history().isEmpty()) {
                Thread.onSpinWait();
              }
              producer.errorNext(new org.apache.kafka.common.KafkaException("synthetic"));
            });
    failer.start();

    assertThatThrownBy(() -> publisher.publish(message))
        .isInstanceOf(EventPublicationException.class);
  }

  @Test
  void unknownEventTypeIsRejectedBeforeAnySpan() {
    var producer =
        new MockProducer<String, String>(
            true, null, new StringSerializer(), new StringSerializer());
    var publisher = new KafkaEventPublisher(producer, OpenTelemetry.noop(), "dev");
    var message = new OutboxMessage(UUID.randomUUID(), UUID.randomUUID(), "Unknown", "{}", 0, NOW);

    assertThatThrownBy(() -> publisher.publish(message))
        .isInstanceOf(EventPublicationException.class);
    assertThat(producer.history()).isEmpty();
  }
}
