package ec.gob.sumak.incident.adapter.in.kafka;

import ec.gob.sumak.incident.adapter.IncidentTelemetry;
import ec.gob.sumak.incident.application.EventRejectedException;
import ec.gob.sumak.incident.application.LocationResult;
import ec.gob.sumak.incident.application.LocationResultService;
import ec.gob.sumak.messaging.ConsumedRecords;
import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import ec.gob.sumak.messaging.KafkaTracing;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Decides, per record, whether the offset may be committed. */
final class LocationResultProcessor {
  enum Decision {
    COMMIT,
    PAUSE_PARTITION
  }

  /** Where permanently rejected records go. */
  @FunctionalInterface
  interface DeadLetters {
    void send(DeadLetter letter) throws KafkaDeadLetterSender.UnconfirmedException;
  }

  private static final Logger LOG = LoggerFactory.getLogger(LocationResultProcessor.class);
  private static final String OPERATION = "location_result_consume";

  private final LocationResultService service;
  private final DeadLetters deadLetters;
  private final IncidentTelemetry telemetry;
  private final Map<String, String> typeByTopic;

  LocationResultProcessor(
      LocationResultService service,
      DeadLetters deadLetters,
      IncidentTelemetry telemetry,
      Map<String, String> typeByTopic) {
    this.service = service;
    this.deadLetters = deadLetters;
    this.telemetry = telemetry;
    this.typeByTopic = Map.copyOf(typeByTopic);
  }

  Decision process(ConsumerRecord<String, byte[]> record) {
    return ConsumedRecords.process(
        record,
        new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject),
        LOG,
        OPERATION,
        () -> handle(record));
  }

  private Decision handle(ConsumerRecord<String, byte[]> record) {
    LocationResult result;
    try {
      result = LocationResultParser.parse(typeByTopic.get(record.topic()), record.value());
    } catch (IllegalArgumentException malformed) {
      return deadLetter(record, "unknown", "EVENT_MALFORMED");
    }
    try {
      var outcome = service.apply(result);
      if (outcome == LocationResultService.Outcome.DIGEST_MISMATCH) {
        return deadLetter(record, result.eventId().toString(), "EVENT_DIGEST_MISMATCH");
      }
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .log("Event {} event_id={}: offset may be committed", outcome, result.eventId());
      return Decision.COMMIT;
    } catch (EventRejectedException rejected) {
      return deadLetter(record, result.eventId().toString(), "EVENT_REJECTED");
    } catch (RuntimeException failure) {
      // Infrastructure or unexpected: keep the record and try again later.
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "CONSUME_FAILED")
          .log("Failure {}: partition paused", failure.getClass().getSimpleName());
      return Decision.PAUSE_PARTITION;
    }
  }

  private Decision deadLetter(ConsumerRecord<String, byte[]> record, String eventId, String code) {
    try {
      deadLetters.send(
          new DeadLetter(
              eventId,
              code,
              ConsumedRecords.sha256(record.value()),
              record.topic(),
              record.partition(),
              record.offset()));
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", code)
          .log("Record quarantined in the dead-letter topic");
      return Decision.COMMIT;
    } catch (KafkaDeadLetterSender.UnconfirmedException unconfirmed) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "DLQ_UNAVAILABLE")
          .log("Dead letter not confirmed ({}): partition paused", code);
      return Decision.PAUSE_PARTITION;
    }
  }
}
