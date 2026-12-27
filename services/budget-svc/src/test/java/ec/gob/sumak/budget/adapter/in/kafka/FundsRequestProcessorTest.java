package ec.gob.sumak.budget.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.budget.adapter.BudgetTelemetry;
import ec.gob.sumak.budget.adapter.in.kafka.FundsRequestProcessor.Decision;
import ec.gob.sumak.budget.application.ReserveFundsService.Command;
import ec.gob.sumak.budget.application.ReserveFundsService.Outcome;
import ec.gob.sumak.messaging.KafkaTracing;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

class FundsRequestProcessorTest {
  private static final String EVENT =
      """
      {"eventId":"11111111-1111-4111-8111-111111111111","certificateRef":"c1000000-0000-4000-8000-000000000001",
       "workRef":"d1000000-0000-4000-8000-000000000001","lineRef":"a1000000-0000-4000-8000-000000000001",
       "requestRef":"b1000000-0000-4000-8000-000000000001","claimedAmount":%s,"state":"REGISTERED","version":1}
      """;

  private final List<String> quarantined = new ArrayList<>();
  private final List<Command> received = new ArrayList<>();
  private Function<Command, Outcome> reservation =
      command -> {
        received.add(command);
        return Outcome.RESERVED;
      };

  private Decision run(String json) {
    var telemetry = BudgetTelemetry.noop();
    var processor =
        new FundsRequestProcessor(
            command -> reservation.apply(command),
            (record, code) -> quarantined.add(code),
            new KafkaTracing(telemetry::start, telemetry::mdc, telemetry::inject));
    return processor.process(
        new ConsumerRecord<>("topic", 0, 7L, "key", json.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void aValidEventIsReservedAndItsOffsetCommits() {
    assertThat(run(EVENT.formatted("\"125.50\""))).isEqualTo(Decision.COMMIT);

    assertThat(received)
        .singleElement()
        .satisfies(
            command -> {
              assertThat(command.request().amount()).isEqualByComparingTo("125.50");
              assertThat(command.request().sourceKind()).isEqualTo("PAYMENT_VOUCHER");
            });
    assertThat(quarantined).isEmpty();
  }

  @Test
  void aJsonNumberKeepsItsExactCents() {
    run(EVENT.formatted("0.10"));

    assertThat(received.getFirst().request().amount()).isEqualByComparingTo("0.10");
  }

  @Test
  void anAmountThatIsNotPositiveIsQuarantinedBeforeAnyReservation() {
    assertThat(run(EVENT.formatted("0"))).isEqualTo(Decision.COMMIT);
    assertThat(run(EVENT.formatted("-5.00"))).isEqualTo(Decision.COMMIT);
    assertThat(run(EVENT.formatted("1.005"))).isEqualTo(Decision.COMMIT);

    assertThat(quarantined)
        .containsExactly("EVENT_MALFORMED", "EVENT_MALFORMED", "EVENT_MALFORMED");
    assertThat(received).isEmpty();
  }

  @Test
  void garbageIsQuarantined() {
    assertThat(run("not json")).isEqualTo(Decision.COMMIT);
    assertThat(run("{}")).isEqualTo(Decision.COMMIT);

    assertThat(quarantined).containsExactly("EVENT_MALFORMED", "EVENT_MALFORMED");
  }

  @Test
  void anEventIdReusedWithOtherContentIsQuarantined() {
    reservation = command -> Outcome.EVENT_CONFLICT;

    assertThat(run(EVENT.formatted("1.00"))).isEqualTo(Decision.COMMIT);
    assertThat(quarantined).containsExactly("EVENT_INTEGRITY");
  }

  @Test
  void aStoreFailurePausesThePartitionInsteadOfSkippingTheRecord() {
    reservation =
        command -> {
          throw new IllegalStateException("db down");
        };

    assertThat(run(EVENT.formatted("1.00"))).isEqualTo(Decision.PAUSE_PARTITION);
    assertThat(quarantined).isEmpty();
  }
}
