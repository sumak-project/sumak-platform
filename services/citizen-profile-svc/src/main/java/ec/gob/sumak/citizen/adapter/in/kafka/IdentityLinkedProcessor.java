package ec.gob.sumak.citizen.adapter.in.kafka;

import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.application.ApplyOutcome;
import ec.gob.sumak.citizen.application.EventIntegrityException;
import ec.gob.sumak.citizen.application.IdentityLinkedEvent;
import ec.gob.sumak.citizen.application.IdentityLinkedUseCase;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.resilience.CircuitOpenException;
import ec.gob.sumak.resilience.Policy;
import ec.gob.sumak.resilience.ResilienceException;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles one record: parse, apply through the resilience policy (retry with backoff and jitter,
 * circuit breaker, timeout per attempt) and decide whether the offset may be committed. The apply
 * returns only after its database transaction committed, so {@code COMMIT} is always "after
 * commit". Logs carry event id, error code and offsets; never payload or account references.
 */
final class IdentityLinkedProcessor {
  /** What the poll loop must do with the record. */
  enum Decision {
    /** Processed, ignored or quarantined: commit the offset. */
    COMMIT,
    /** Cannot continue now (gap, open circuit, dead letter not confirmed): do not commit. */
    PAUSE_PARTITION
  }

  private static final Logger LOG = LoggerFactory.getLogger(IdentityLinkedProcessor.class);
  private static final String OPERATION = "identity_linked_consume";

  private final IdentityLinkedUseCase useCase;
  private final Policy applyPolicy;
  private final DeadLetterPublisher deadLetters;
  private final CitizenTelemetry telemetry;

  IdentityLinkedProcessor(
      IdentityLinkedUseCase useCase,
      Policy applyPolicy,
      DeadLetterPublisher deadLetters,
      CitizenTelemetry telemetry) {
    this.useCase = useCase;
    this.applyPolicy = applyPolicy;
    this.deadLetters = deadLetters;
    this.telemetry = telemetry;
  }

  /** A failure that can never succeed on retry: the event or its data is wrong. */
  static boolean isPermanent(Throwable failure) {
    return failure instanceof EventIntegrityException
        || failure instanceof IllegalArgumentException
        || failure instanceof IllegalStateException;
  }

  Decision process(ConsumerRecord<String, byte[]> record) {
    long started = System.nanoTime();
    Span span = telemetry.start(record.topic() + " process", SpanKind.CONSUMER, carrier(record));
    span.setAttribute("messaging.system", "kafka");
    span.setAttribute("messaging.destination.name", record.topic());
    span.setAttribute("messaging.operation", "process");
    span.setAttribute("messaging.kafka.partition", record.partition());
    span.setAttribute("messaging.kafka.offset", record.offset());
    try (var traceScope = telemetry.mdc(span);
        var correlation = CorrelationId.open(header(record, CorrelationId.HEADER))) {
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .log("Record received partition={} offset={}", record.partition(), record.offset());
      Decision decision = handle(record, started);
      span.setAttribute("sumak.decision", decision.name());
      return decision;
    } catch (RuntimeException failure) {
      CitizenTelemetry.fail(span, failure);
      throw failure;
    } finally {
      span.end();
    }
  }

  private Decision handle(ConsumerRecord<String, byte[]> record, long started) {
    IdentityLinkedParser.Parsed parsed;
    try {
      parsed = IdentityLinkedParser.parse(record.value());
    } catch (MalformedEventException malformed) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_MALFORMED")
          .log("Record rejected: {}", malformed.getMessage());
      return deadLetter(record, "unknown", "EVENT_MALFORMED", started);
    }
    if (parsed.event().isEmpty()) {
      LOG.atDebug()
          .addKeyValue("operation", OPERATION)
          .log("Skipping event type {} on the shared identity topic", parsed.eventType());
      return Decision.COMMIT;
    }
    IdentityLinkedEvent event = parsed.event().get();
    try {
      ApplyOutcome outcome = applyPolicy.execute(() -> useCase.apply(event));
      if (outcome == ApplyOutcome.VERSION_GAP) {
        LOG.atWarn()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "VERSION_GAP")
            .log(
                "Version gap for event_id={}: pausing the partition, offset not committed",
                event.eventId());
        return Decision.PAUSE_PARTITION;
      }
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Event {} event_id={}: offset may be committed", outcome, event.eventId());
      return Decision.COMMIT;
    } catch (CircuitOpenException open) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "CIRCUIT_OPEN")
          .log("Store circuit is open: pausing the partition, offset not committed");
      return Decision.PAUSE_PARTITION;
    } catch (ResilienceException exhausted) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "RETRIES_EXHAUSTED")
          .log("Retries exhausted for event_id={}", event.eventId());
      return deadLetter(record, event, "RETRIES_EXHAUSTED", started);
    } catch (RuntimeException failure) {
      String code =
          failure instanceof EventIntegrityException ? "EVENT_INTEGRITY" : "EVENT_REJECTED";
      if (!isPermanent(failure)) {
        // Unexpected non-retried failure: keep the record, do not lose it.
        LOG.atError()
            .addKeyValue("operation", OPERATION)
            .addKeyValue("error_code", "CONSUME_FAILED")
            .log("Unexpected failure {}: partition paused", failure.getClass().getSimpleName());
        return Decision.PAUSE_PARTITION;
      }
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", code)
          .log("Event event_id={} is permanently rejected ({})", event.eventId(), code);
      return deadLetter(record, event, code, started);
    }
  }

  private Decision deadLetter(
      ConsumerRecord<String, byte[]> record, IdentityLinkedEvent event, String code, long started) {
    return deadLetter(record, event.eventId().toString(), code, started);
  }

  private Decision deadLetter(
      ConsumerRecord<String, byte[]> record, String eventId, String code, long started) {
    var letter =
        new DeadLetter(
            eventId,
            code,
            IdentityLinkedParser.sha256(record.value()),
            record.topic(),
            record.partition(),
            record.offset());
    try {
      deadLetters.publish(letter);
      LOG.atInfo()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", code)
          .addKeyValue("duration_ms", millisSince(started))
          .log("Record quarantined in the dead-letter topic; offset may be committed");
      return Decision.COMMIT;
    } catch (DeadLetterPublisher.DeadLetterException unconfirmed) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "DLQ_UNAVAILABLE")
          .log("Dead letter not confirmed ({}): partition paused, offset not committed", code);
      return Decision.PAUSE_PARTITION;
    }
  }

  private static Map<String, String> carrier(ConsumerRecord<String, byte[]> record) {
    var carrier = new HashMap<String, String>();
    for (String name : new String[] {"traceparent", "tracestate"}) {
      String value = header(record, name);
      if (value != null) {
        carrier.put(name, value);
      }
    }
    return carrier;
  }

  private static String header(ConsumerRecord<String, byte[]> record, String name) {
    Header header = record.headers().lastHeader(name);
    return header == null || header.value() == null
        ? null
        : new String(header.value(), StandardCharsets.UTF_8);
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
