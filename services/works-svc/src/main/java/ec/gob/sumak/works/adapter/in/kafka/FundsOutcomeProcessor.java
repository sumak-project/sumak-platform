package ec.gob.sumak.works.adapter.in.kafka;

import ec.gob.sumak.messaging.ConsumedRecords;
import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Command;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Outcome;
import java.util.function.Function;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One funds answer under a CONSUMER span. A broken, conflicting or unmatched answer is quarantined;
 * a store failure pauses the partition so the record is retried, never skipped.
 */
final class FundsOutcomeProcessor {
  enum Decision {
    COMMIT,
    PAUSE_PARTITION
  }

  /** Quarantines a record; throws when the dead letter was not acknowledged. */
  @FunctionalInterface
  interface DeadLetters {
    void quarantine(ConsumerRecord<String, byte[]> record, String errorCode)
        throws KafkaDeadLetterSender.UnconfirmedException;
  }

  private static final Logger LOG = LoggerFactory.getLogger(FundsOutcomeProcessor.class);
  private static final String OPERATION = "funds_outcome_consume";

  private final Function<Command, Outcome> application;
  private final DeadLetters deadLetters;
  private final KafkaTracing tracing;

  FundsOutcomeProcessor(
      Function<Command, Outcome> application, DeadLetters deadLetters, KafkaTracing tracing) {
    this.application = application;
    this.deadLetters = deadLetters;
    this.tracing = tracing;
  }

  Decision process(ConsumerRecord<String, byte[]> record) {
    return ConsumedRecords.process(record, tracing, LOG, OPERATION, () -> handle(record));
  }

  private Decision handle(ConsumerRecord<String, byte[]> record) {
    try {
      var command = FundsOutcomeParser.parse(record.value());
      if (command.isEmpty()) {
        LOG.atDebug().addKeyValue("operation", OPERATION).log("Answer for another source skipped");
        return Decision.COMMIT;
      }
      var code = refusal(application.apply(command.get()));
      return code == null ? Decision.COMMIT : quarantine(record, code);
    } catch (MalformedFundsOutcomeException malformed) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_MALFORMED")
          .log("Record rejected: {}", malformed.getMessage());
      return quarantine(record, "EVENT_MALFORMED");
    } catch (RuntimeException failure) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "CONSUME_FAILED")
          .log("Failure {}: partition paused", failure.getClass().getSimpleName());
      return Decision.PAUSE_PARTITION;
    }
  }

  /** The dead-letter code of an answer that cannot be applied; null when it was handled. */
  private static String refusal(Outcome outcome) {
    return switch (outcome) {
      case EVENT_CONFLICT -> "EVENT_INTEGRITY";
      case UNKNOWN_REQUEST -> "UNKNOWN_REQUEST";
      case MISMATCH -> "EVENT_MISMATCH";
      case APPLIED, STALE, DUPLICATE_EVENT -> null;
    };
  }

  private Decision quarantine(ConsumerRecord<String, byte[]> record, String code) {
    try {
      deadLetters.quarantine(record, code);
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
