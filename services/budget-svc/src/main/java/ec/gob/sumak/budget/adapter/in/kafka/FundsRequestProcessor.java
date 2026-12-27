package ec.gob.sumak.budget.adapter.in.kafka;

import ec.gob.sumak.budget.application.ReserveFundsService.Command;
import ec.gob.sumak.budget.application.ReserveFundsService.Outcome;
import ec.gob.sumak.messaging.ConsumedRecords;
import ec.gob.sumak.messaging.KafkaDeadLetterSender;
import ec.gob.sumak.messaging.KafkaTracing;
import java.util.function.Function;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One record of the funds saga under a CONSUMER span. A broken or conflicting event is quarantined;
 * a store failure pauses the partition so the record is retried, never skipped.
 */
final class FundsRequestProcessor {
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

  private static final Logger LOG = LoggerFactory.getLogger(FundsRequestProcessor.class);
  private static final String OPERATION = "funds_request_consume";

  private final Function<Command, Outcome> reservation;
  private final DeadLetters deadLetters;
  private final KafkaTracing tracing;

  FundsRequestProcessor(
      Function<Command, Outcome> reservation, DeadLetters deadLetters, KafkaTracing tracing) {
    this.reservation = reservation;
    this.deadLetters = deadLetters;
    this.tracing = tracing;
  }

  Decision process(ConsumerRecord<String, byte[]> record) {
    return ConsumedRecords.process(record, tracing, LOG, OPERATION, () -> handle(record));
  }

  private Decision handle(ConsumerRecord<String, byte[]> record) {
    Command command;
    try {
      command = PaymentVoucherRegisteredParser.parse(record.value());
    } catch (MalformedFundsRequestException malformed) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "EVENT_MALFORMED")
          .log("Record rejected: {}", malformed.getMessage());
      return quarantine(record, "EVENT_MALFORMED");
    }
    try {
      return reservation.apply(command) == Outcome.EVENT_CONFLICT
          ? quarantine(record, "EVENT_INTEGRITY")
          : Decision.COMMIT;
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
