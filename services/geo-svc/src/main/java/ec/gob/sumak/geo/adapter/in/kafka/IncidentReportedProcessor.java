package ec.gob.sumak.geo.adapter.in.kafka;

import ec.gob.sumak.geo.adapter.GeoTelemetry;
import ec.gob.sumak.geo.application.EventIntegrityException;
import ec.gob.sumak.geo.application.IncidentReport;
import ec.gob.sumak.geo.application.ValidateIncidentLocationService;
import ec.gob.sumak.messaging.ConsumedRecords;
import ec.gob.sumak.messaging.KafkaTracing;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles one record. A broken event is dead-lettered; a store failure pauses the partition so the
 * record is tried again while it is still retained. Logs never carry the payload.
 */
final class IncidentReportedProcessor {
  enum Decision {
    COMMIT,
    PAUSE_PARTITION
  }

  private static final Logger LOG = LoggerFactory.getLogger(IncidentReportedProcessor.class);
  private static final String OPERATION = "incident_reported_consume";

  private final ValidateIncidentLocationService service;
  private final DeadLetterPublisher deadLetters;
  private final GeoTelemetry telemetry;

  IncidentReportedProcessor(
      ValidateIncidentLocationService service,
      DeadLetterPublisher deadLetters,
      GeoTelemetry telemetry) {
    this.service = service;
    this.deadLetters = deadLetters;
    this.telemetry = telemetry;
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
    long started = System.nanoTime();
    IncidentReport report;
    try {
      report = IncidentReportedParser.parse(record.value());
    } catch (MalformedEventException malformed) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_MALFORMED")
          .log("Record rejected: {}", malformed.getMessage());
      return deadLetter(record, "EVENT_MALFORMED");
    }
    try {
      var outcome = service.validate(report);
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
          .log("Event {} event_id={}: offset may be committed", outcome, report.eventId());
      return Decision.COMMIT;
    } catch (EventIntegrityException mismatch) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_INTEGRITY")
          .log("Event event_id={} is permanently rejected", report.eventId());
      return deadLetter(record, "EVENT_INTEGRITY");
    } catch (RuntimeException failure) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "CONSUME_FAILED")
          .log("Failure {}: partition paused", failure.getClass().getSimpleName());
      return Decision.PAUSE_PARTITION;
    }
  }

  private Decision deadLetter(ConsumerRecord<String, byte[]> record, String code) {
    try {
      deadLetters.publish(record, code);
      return Decision.COMMIT;
    } catch (DeadLetterPublisher.DeadLetterException unconfirmed) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "DLQ_UNAVAILABLE")
          .log("Dead letter not confirmed ({}): partition paused", code);
      return Decision.PAUSE_PARTITION;
    }
  }
}
