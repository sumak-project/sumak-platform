package ec.gob.sumak.works.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.messaging.KafkaTracing;
import ec.gob.sumak.works.adapter.WorksTelemetry;
import ec.gob.sumak.works.adapter.in.kafka.FundsOutcomeProcessor.Decision;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Command;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Kind;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Outcome;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

class FundsOutcomeProcessorTest {
  private static final String HEAD =
      "{\"eventId\":\"11111111-1111-4111-8111-111111111111\","
          + "\"requestRef\":\"b1000000-0000-4000-8000-000000000001\","
          + "\"sourceKind\":\"%s\",\"sourceRef\":\"c1000000-0000-4000-8000-000000000001\",";
  private static final String RESERVED =
      HEAD
          + "\"commitmentRef\":\"e1000000-0000-4000-8000-000000000001\",\"amount\":%s,"
          + "\"state\":\"RESERVED\",\"version\":1}";
  private static final String REJECTED =
      HEAD + "\"reasonCode\":\"INSUFFICIENT_FUNDS\",\"state\":\"REJECTED\",\"version\":1}";

  private final List<String> quarantined = new ArrayList<>();
  private final List<Command> received = new ArrayList<>();
  private Function<Command, Outcome> application =
      command -> {
        received.add(command);
        return Outcome.APPLIED;
      };

  private Decision run(String json) {
    var telemetry = WorksTelemetry.noop();
    var processor =
        new FundsOutcomeProcessor(
            command -> application.apply(command),
            (record, code) -> quarantined.add(code),
            new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject));
    return processor.process(
        new ConsumerRecord<>("topic", 0, 7L, "key", json.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void aReservationIsAppliedWithItsExactAmountAndItsOffsetCommits() {
    assertThat(run(RESERVED.formatted("PAYMENT_VOUCHER", "\"125.50\""))).isEqualTo(Decision.COMMIT);

    assertThat(received)
        .singleElement()
        .satisfies(
            command -> {
              assertThat(command.kind()).isEqualTo(Kind.RESERVED);
              assertThat(command.amount()).isEqualByComparingTo("125.50");
              assertThat(command.commitmentRef()).isNotNull();
            });
    assertThat(quarantined).isEmpty();
  }

  @Test
  void aJsonNumberKeepsItsExactCents() {
    run(RESERVED.formatted("PAYMENT_VOUCHER", "0.10"));

    assertThat(received.getFirst().amount()).isEqualByComparingTo("0.10");
  }

  @Test
  void aRejectionCarriesItsReason() {
    run(REJECTED.formatted("PAYMENT_VOUCHER"));

    assertThat(received.getFirst().kind()).isEqualTo(Kind.REJECTED);
    assertThat(received.getFirst().reasonCode()).isEqualTo("INSUFFICIENT_FUNDS");
  }

  @Test
  void anAnswerAboutAnotherSourceIsSkippedWithoutDeadLetter() {
    assertThat(run(REJECTED.formatted("INCIDENT_REPAIR"))).isEqualTo(Decision.COMMIT);

    assertThat(received).isEmpty();
    assertThat(quarantined).isEmpty();
  }

  @Test
  void garbageAndIncompleteAnswersAreQuarantined() {
    assertThat(run("not json")).isEqualTo(Decision.COMMIT);
    assertThat(run("{}")).isEqualTo(Decision.COMMIT);
    assertThat(run(RESERVED.formatted("PAYMENT_VOUCHER", "\"abc\""))).isEqualTo(Decision.COMMIT);
    assertThat(run(RESERVED.formatted("PAYMENT_VOUCHER", "null"))).isEqualTo(Decision.COMMIT);

    assertThat(quarantined)
        .containsExactly(
            "EVENT_MALFORMED", "EVENT_MALFORMED", "EVENT_MALFORMED", "EVENT_MALFORMED");
    assertThat(received).isEmpty();
  }

  @Test
  void conflictingUnknownAndMismatchingAnswersAreQuarantinedWithTheirOwnCode() {
    var json = REJECTED.formatted("PAYMENT_VOUCHER");
    application = command -> Outcome.EVENT_CONFLICT;
    run(json);
    application = command -> Outcome.UNKNOWN_REQUEST;
    run(json);
    application = command -> Outcome.MISMATCH;
    run(json);

    assertThat(quarantined).containsExactly("EVENT_INTEGRITY", "UNKNOWN_REQUEST", "EVENT_MISMATCH");
  }

  @Test
  void staleAndDuplicateAnswersCommitWithoutDeadLetter() {
    var json = REJECTED.formatted("PAYMENT_VOUCHER");
    application = command -> Outcome.STALE;
    assertThat(run(json)).isEqualTo(Decision.COMMIT);
    application = command -> Outcome.DUPLICATE_EVENT;
    assertThat(run(json)).isEqualTo(Decision.COMMIT);

    assertThat(quarantined).isEmpty();
  }

  @Test
  void aStoreFailurePausesThePartitionInsteadOfSkippingTheRecord() {
    application =
        command -> {
          throw new IllegalStateException("db down");
        };

    assertThat(run(REJECTED.formatted("PAYMENT_VOUCHER"))).isEqualTo(Decision.PAUSE_PARTITION);
    assertThat(quarantined).isEmpty();
  }
}
