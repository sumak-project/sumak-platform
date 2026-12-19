package ec.gob.sumak.geo.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.geo.Samples;
import ec.gob.sumak.geo.adapter.TestTelemetry;
import ec.gob.sumak.geo.adapter.in.kafka.IncidentReportedProcessor.Decision;
import ec.gob.sumak.geo.application.InMemoryGeo;
import ec.gob.sumak.geo.logging.LogCapture;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class IncidentReportedProcessorTest {
  private final InMemoryGeo geo = new InMemoryGeo();
  private final TestTelemetry otel = new TestTelemetry();
  private final List<String> deadLetters = new ArrayList<>();
  private boolean deadLetterDown;
  private final IncidentReportedProcessor processor =
      new IncidentReportedProcessor(
          geo.service(),
          (record, code) -> {
            if (deadLetterDown) {
              throw new DeadLetterPublisher.DeadLetterException(new IllegalStateException());
            }
            deadLetters.add(code);
          },
          otel.telemetry);

  @AfterEach
  void close() {
    otel.close();
  }

  private static ConsumerRecord<String, byte[]> record(byte[] value) {
    return new ConsumerRecord<>("dev.sumak.incident.incident-reported.v1", 0, 0, "key", value);
  }

  @Test
  void processedAndDuplicateRecordsAreCommitted() {
    var record = record(Samples.incidentReported(UUID.randomUUID(), UUID.randomUUID()));

    assertThat(processor.process(record)).isEqualTo(Decision.COMMIT);
    assertThat(processor.process(record)).isEqualTo(Decision.COMMIT);
    assertThat(geo.events).hasSize(1);
    assertThat(deadLetters).isEmpty();
  }

  @Test
  void malformedRecordIsDeadLettered() {
    var badPoint =
        record(
            Samples.incidentReported(UUID.randomUUID(), UUID.randomUUID(), "95.5", "-78.2", "1"));

    assertThat(processor.process(badPoint)).isEqualTo(Decision.COMMIT);
    assertThat(processor.process(record("{".getBytes(StandardCharsets.UTF_8))))
        .isEqualTo(Decision.COMMIT);
    assertThat(processor.process(record(null))).isEqualTo(Decision.COMMIT);
    assertThat(deadLetters).containsOnly("EVENT_MALFORMED").hasSize(3);
    assertThat(geo.events).isEmpty();
  }

  @Test
  void aggregateVersionOutsideTheLongRangeIsDeadLettered() {
    var json =
        new String(
            Samples.incidentReported(UUID.randomUUID(), UUID.randomUUID()), StandardCharsets.UTF_8);
    var huge = json.replaceFirst("(\"aggregateVersion\"\\s*:\\s*)\\d+", "$199999999999999999999");
    assertThat(huge).isNotEqualTo(json);

    assertThat(processor.process(record(huge.getBytes(StandardCharsets.UTF_8))))
        .isEqualTo(Decision.COMMIT);
    assertThat(deadLetters).containsExactly("EVENT_MALFORMED");
    assertThat(geo.events).isEmpty();
  }

  @Test
  void reusedEventIdIsDeadLettered() {
    UUID eventId = UUID.randomUUID();
    processor.process(record(Samples.incidentReported(eventId, UUID.randomUUID())));
    processor.process(record(Samples.incidentReported(eventId, UUID.randomUUID())));

    assertThat(deadLetters).containsExactly("EVENT_INTEGRITY");
  }

  @Test
  void storeFailureAndUnconfirmedDeadLetterPauseThePartition() {
    geo.failure = new IllegalStateException("down");
    assertThat(
            processor.process(
                record(Samples.incidentReported(UUID.randomUUID(), UUID.randomUUID()))))
        .isEqualTo(Decision.PAUSE_PARTITION);

    deadLetterDown = true;
    assertThat(processor.process(record(new byte[0]))).isEqualTo(Decision.PAUSE_PARTITION);
  }

  @Test
  void coordinatesNeverReachLogsOrSpans() {
    try (var logs = new LogCapture()) {
      processor.process(record(Samples.incidentReported(UUID.randomUUID(), UUID.randomUUID())));
      geo.covered = false;
      processor.process(record(Samples.incidentReported(UUID.randomUUID(), UUID.randomUUID())));
      geo.failure = new IllegalStateException(Samples.LATITUDE);
      processor.process(record(Samples.incidentReported(UUID.randomUUID(), UUID.randomUUID())));

      String emitted = logs.output() + otel.exporter.getFinishedSpanItems();
      assertThat(emitted).contains("incident_reported_consume");
      assertThat(emitted)
          .doesNotContain("0512345", "2854321", "latitude", "longitude", "accuracyMeters");
    }
    assertThat(geo.events)
        .allSatisfy(
            event ->
                assertThat(event.envelope())
                    .doesNotContain("0512345", "2854321", "latitude", "longitude"));
  }
}
