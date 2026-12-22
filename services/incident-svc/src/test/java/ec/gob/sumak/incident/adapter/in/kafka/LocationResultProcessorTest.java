package ec.gob.sumak.incident.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.application.InMemoryIncidents;
import ec.gob.sumak.incident.application.LocationResult;
import ec.gob.sumak.incident.application.LocationResultService;
import ec.gob.sumak.incident.application.ReportIncidentCommand;
import ec.gob.sumak.incident.application.ReportIncidentService;
import ec.gob.sumak.incident.domain.GeoPoint;
import ec.gob.sumak.incident.domain.IncidentStatus;
import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

/** Consumer side of contracts/events/geo-v1. */
class LocationResultProcessorTest {
  private final InMemoryIncidents store = new InMemoryIncidents();
  private final List<DeadLetter> dead = new ArrayList<>();
  private final LocationResultProcessor processor =
      new LocationResultProcessor(
          new LocationResultService(store, store, store, store, Clock.systemUTC()),
          dead::add,
          IncidentTelemetry.noop(),
          Map.of("ok", LocationResult.VALIDATED, "no", LocationResult.REJECTED));

  private UUID reported() {
    return new ReportIncidentService(store, store, store, store, Clock.systemUTC())
        .report(
            new ReportIncidentCommand(
                UUID.randomUUID(),
                "ROAD",
                "s",
                "d",
                new GeoPoint(0, 0, 1),
                null,
                UUID.randomUUID(),
                UUID.randomUUID()))
        .id();
  }

  private static ConsumerRecord<String, byte[]> record(String topic, String json) {
    return new ConsumerRecord<>(topic, 0, 0, "key", json.getBytes(StandardCharsets.UTF_8));
  }

  private static String envelope(UUID incident, String extra) {
    return "{\"eventId\":\""
        + UUID.randomUUID()
        + "\",\"occurredAt\":\"2026-12-19T12:00:00Z\",\"aggregateId\":\""
        + incident
        + "\",\"aggregateVersion\":1,\"incidentRef\":\""
        + incident
        + "\","
        + extra
        + "}";
  }

  @Test
  void validatedAndRejectedFactsAreApplied() {
    var accepted = reported();
    var rejected = reported();

    processor.process(
        record(
            "ok",
            envelope(
                accepted, "\"parishRef\":\"" + UUID.randomUUID() + "\",\"territoryVersion\":1")));
    processor.process(record("no", envelope(rejected, "\"reasonCode\":\"INSUFFICIENT_ACCURACY\"")));

    assertThat(store.lock(accepted).orElseThrow().status()).isEqualTo(IncidentStatus.PENDING);
    assertThat(store.lock(rejected).orElseThrow().status()).isEqualTo(IncidentStatus.REJECTED);
    assertThat(dead).isEmpty();
  }

  @Test
  void poisonRecordsAreQuarantinedAndCommitted() {
    var incident = reported();
    for (String json :
        new String[] {
          "not json",
          "{}",
          envelope(incident, "\"reasonCode\":\"OTHER\""),
          envelope(UUID.randomUUID(), "\"reasonCode\":\"OUTSIDE_TERRITORY\""),
          envelope(incident, "\"reasonCode\":\"OUTSIDE_TERRITORY\"")
              .replace("\"aggregateVersion\":1", "\"aggregateVersion\":99999999999999999999")
        }) {
      assertThat(processor.process(record("no", json)))
          .isEqualTo(LocationResultProcessor.Decision.COMMIT);
    }

    assertThat(dead)
        .extracting(DeadLetter::errorCode)
        .containsExactly(
            "EVENT_MALFORMED",
            "EVENT_MALFORMED",
            "EVENT_MALFORMED",
            "EVENT_REJECTED",
            "EVENT_MALFORMED");
    assertThat(store.statusChanges).isEmpty();
  }

  @Test
  void unconfirmedQuarantinePausesThePartition() {
    var failing =
        new LocationResultProcessor(
            new LocationResultService(store, store, store, store, Clock.systemUTC()),
            letter -> {
              throw unconfirmed();
            },
            IncidentTelemetry.noop(),
            Map.of("no", LocationResult.REJECTED));

    assertThat(failing.process(record("no", "not json")))
        .isEqualTo(LocationResultProcessor.Decision.PAUSE_PARTITION);
  }

  private static KafkaDeadLetterSender.UnconfirmedException unconfirmed()
      throws KafkaDeadLetterSender.UnconfirmedException {
    var producer =
        new org.apache.kafka.clients.producer.MockProducer<>(
            true,
            null,
            new org.apache.kafka.common.serialization.StringSerializer(),
            new org.apache.kafka.common.serialization.StringSerializer());
    producer.sendException = new org.apache.kafka.common.KafkaException("down");
    try (var sender =
        new KafkaDeadLetterSender(
            producer,
            new KafkaDeadLetterSender.Origin(
                org.slf4j.LoggerFactory.getLogger(LocationResultProcessorTest.class),
                "test",
                "dlq",
                Clock.systemUTC()))) {
      try {
        sender.send(new DeadLetter("e", "c", "d", "t", 0, 0));
      } catch (KafkaDeadLetterSender.UnconfirmedException expected) {
        return expected;
      }
    }
    throw new AssertionError("the send should have failed");
  }
}
