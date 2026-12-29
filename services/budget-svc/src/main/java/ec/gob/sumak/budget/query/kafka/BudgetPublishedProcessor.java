package ec.gob.sumak.budget.query.kafka;

import ec.gob.sumak.budget.query.BudgetPublishedFact;
import ec.gob.sumak.budget.query.BudgetPublishedParser;
import ec.gob.sumak.budget.query.BudgetPublishedProjector;
import ec.gob.sumak.budget.query.EventIntegrityException;
import ec.gob.sumak.budget.query.MalformedEventException;
import ec.gob.sumak.messaging.ConsumedRecords;
import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import ec.gob.sumak.messaging.KafkaTracing;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles one record under a CONSUMER span. A broken event is dead-lettered (ids and digest only);
 * a read-store failure pauses the partition so the record is tried again, never skipped.
 */
final class BudgetPublishedProcessor {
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

  private static final Logger LOG = LoggerFactory.getLogger(BudgetPublishedProcessor.class);
  private static final String OPERATION = "budget_published_consume";

  private final BudgetPublishedProjector projector;
  private final DeadLetters deadLetters;
  private final KafkaTracing tracing;

  BudgetPublishedProcessor(
      BudgetPublishedProjector projector, DeadLetters deadLetters, KafkaTracing tracing) {
    this.projector = projector;
    this.deadLetters = deadLetters;
    this.tracing = tracing;
  }

  Decision process(ConsumerRecord<String, byte[]> record) {
    return ConsumedRecords.process(record, tracing, LOG, OPERATION, () -> handle(record));
  }

  private Decision handle(ConsumerRecord<String, byte[]> record) {
    BudgetPublishedFact fact;
    try {
      fact = BudgetPublishedParser.parse(record.value());
    } catch (MalformedEventException malformed) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_MALFORMED")
          .log("Record rejected: {}", malformed.getMessage());
      return quarantine(record, "EVENT_MALFORMED");
    }
    try {
      projector.project(fact);
      return Decision.COMMIT;
    } catch (EventIntegrityException integrity) {
      return quarantine(record, "EVENT_INTEGRITY");
    } catch (RuntimeException failure) {
      LOG.atError()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "CONSUME_FAILED")
          .log("Failure {}: partition paused", failure.getClass().getSimpleName());
      return Decision.PAUSE_PARTITION;
    }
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
