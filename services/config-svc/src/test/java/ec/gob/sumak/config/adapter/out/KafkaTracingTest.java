package ec.gob.sumak.config.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.adapter.TestTelemetry;
import ec.gob.sumak.config.application.port.EventPublicationException;
import ec.gob.sumak.config.application.port.OutboxMessage;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KafkaTracingTest {
  @Test
  void unreachableBrokerEndsAProducerSpanWithErrorStatus() {
    var message =
        new OutboxMessage(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "ConfigurationRulePublished",
            "{\"synthetic\":true}",
            0,
            Instant.parse("2026-01-01T00:00:00Z"));
    try (var fixture = new TestTelemetry();
        var publisher = new KafkaEventPublisher("127.0.0.1:1", fixture.telemetry)) {
      assertThatThrownBy(() -> publisher.publish(message))
          .isInstanceOf(EventPublicationException.class);

      var span = fixture.exporter.getFinishedSpanItems().getFirst();
      assertThat(span.getName()).isEqualTo("kafka_publish");
      assertThat(span.getKind()).isEqualTo(SpanKind.PRODUCER);
      assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
      assertThat(span.getAttributes().toString()).doesNotContain("synthetic");
    }
  }
}
