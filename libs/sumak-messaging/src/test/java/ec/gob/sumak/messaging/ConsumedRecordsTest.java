package ec.gob.sumak.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.observability.TraceMdc;
import io.opentelemetry.api.OpenTelemetry;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class ConsumedRecordsTest {
  private enum Decision {
    COMMIT
  }

  private final Map<String, String> seenCarrier = new HashMap<>();

  private KafkaTracing tracing() {
    var tracer = OpenTelemetry.noop().getTracer("test");
    return new KafkaTracing(
        (name, kind, carrier) -> {
          seenCarrier.putAll(carrier);
          return tracer.spanBuilder(name).setSpanKind(kind).startSpan();
        },
        span -> TraceMdc.open(null),
        header -> {});
  }

  private static ConsumerRecord<String, byte[]> record() {
    var record = new ConsumerRecord<>("topic", 0, 4, "key", new byte[0]);
    record.headers().add("traceparent", "synthetic".getBytes(StandardCharsets.UTF_8));
    record
        .headers()
        .add(CorrelationId.HEADER, "corr-test-12345678".getBytes(StandardCharsets.UTF_8));
    return record;
  }

  @Test
  void runsTheHandlerUnderTheCorrelationAndTraceOfTheRecord() {
    var correlation = new String[1];

    Decision decision =
        ConsumedRecords.process(
            record(),
            tracing(),
            LoggerFactory.getLogger(ConsumedRecordsTest.class),
            "consume",
            () -> {
              correlation[0] = CorrelationId.current();
              return Decision.COMMIT;
            });

    assertThat(decision).isEqualTo(Decision.COMMIT);
    assertThat(correlation[0]).isEqualTo("corr-test-12345678");
    assertThat(seenCarrier).containsExactly(Map.entry("traceparent", "synthetic"));
  }

  @Test
  void aHandlerFailurePropagates() {
    var tracing = tracing();
    var record = record();
    var log = LoggerFactory.getLogger(ConsumedRecordsTest.class);

    assertThatThrownBy(
            () ->
                ConsumedRecords.<Decision>process(
                    record,
                    tracing,
                    log,
                    "consume",
                    () -> {
                      throw new IllegalStateException("boom");
                    }))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void digestsBytesAndTreatsMissingAsEmpty() {
    assertThat(ConsumedRecords.sha256(null))
        .isEqualTo(ConsumedRecords.sha256(new byte[0]))
        .hasSize(64);
  }
}
