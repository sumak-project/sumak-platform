package ec.gob.sumak.budget.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.application.ReserveFundsService.Outcome;
import ec.gob.sumak.budget.domain.FundsRequest;
import ec.gob.sumak.budget.domain.LineBalance;
import ec.gob.sumak.budget.domain.RejectionReason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReserveFundsServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");
  private static final UUID LINE = UUID.fromString("a1000000-0000-4000-8000-000000000001");
  private static final UUID REQUEST = UUID.fromString("b1000000-0000-4000-8000-000000000001");
  private static final UUID CERTIFICATE = UUID.fromString("c1000000-0000-4000-8000-000000000001");

  private final InMemoryFunds funds = new InMemoryFunds();
  private final ReserveFundsService service =
      new ReserveFundsService(
          funds, funds, funds, funds, funds, Clock.fixed(NOW, ZoneOffset.UTC), UUID::randomUUID);

  private static FundsRequest request(UUID requestRef, String amount) {
    return new FundsRequest(
        requestRef, "PAYMENT_VOUCHER", CERTIFICATE, LINE, new BigDecimal(amount));
  }

  private static ReserveFundsService.Command command(UUID eventId, FundsRequest request) {
    return new ReserveFundsService.Command(eventId, "digest-" + eventId, request);
  }

  private void line(String codified, String committed, boolean published) {
    funds.lines.put(
        LINE,
        new LineBalance(LINE, new BigDecimal(codified), new BigDecimal(committed), published));
  }

  @Test
  void reservesTheAmountAndEmitsFundsReserved() {
    line("100.00", "20.00", true);

    var outcome = service.reserve(command(UUID.randomUUID(), request(REQUEST, "30.00")));

    assertThat(outcome).isEqualTo(Outcome.RESERVED);
    assertThat(funds.lines.get(LINE).committed()).isEqualByComparingTo("50.00");
    assertThat(funds.commitments).containsKey(REQUEST);
    assertThat(funds.rejected).isEmpty();
    assertThat(funds.reserved)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.requestRef()).isEqualTo(REQUEST);
              assertThat(event.sourceRef()).isEqualTo(CERTIFICATE);
              assertThat(event.commitmentRef())
                  .isEqualTo(funds.commitments.get(REQUEST).commitmentRef());
              assertThat(event.amount()).isEqualByComparingTo("30.00");
              assertThat(event.occurredAt()).isEqualTo(NOW);
            });
  }

  @Test
  void reservesExactlyTheAvailableAmount() {
    line("100.00", "20.00", true);

    assertThat(service.reserve(command(UUID.randomUUID(), request(REQUEST, "80.00"))))
        .isEqualTo(Outcome.RESERVED);
    assertThat(funds.lines.get(LINE).committed()).isEqualByComparingTo("100.00");
  }

  @Test
  void rejectsWhenTheLineCannotCoverTheAmountAndChangesNothing() {
    line("100.00", "90.00", true);

    var outcome = service.reserve(command(UUID.randomUUID(), request(REQUEST, "10.01")));

    assertThat(outcome).isEqualTo(Outcome.REJECTED);
    assertThat(funds.lines.get(LINE).committed()).isEqualByComparingTo("90.00");
    assertThat(funds.reserved).isEmpty();
    assertThat(funds.rejected)
        .singleElement()
        .satisfies(event -> assertThat(event.reasonCode()).isEqualTo("INSUFFICIENT_FUNDS"));
  }

  @Test
  void rejectsAnUnknownLine() {
    var outcome = service.reserve(command(UUID.randomUUID(), request(REQUEST, "1.00")));

    assertThat(outcome).isEqualTo(Outcome.REJECTED);
    assertThat(funds.rejected.getFirst().reasonCode())
        .isEqualTo(RejectionReason.LINE_NOT_FOUND.name());
  }

  @Test
  void rejectsALineOfAnUnpublishedVersion() {
    line("100.00", "0.00", false);

    assertThat(service.reserve(command(UUID.randomUUID(), request(REQUEST, "1.00"))))
        .isEqualTo(Outcome.REJECTED);
    assertThat(funds.rejected.getFirst().reasonCode())
        .isEqualTo(RejectionReason.LINE_NOT_PUBLISHED.name());
  }

  @Test
  void theSameEventTwiceHasNoSecondEffect() {
    line("100.00", "0.00", true);
    var event = command(UUID.randomUUID(), request(REQUEST, "40.00"));

    service.reserve(event);
    var replay = service.reserve(event);

    assertThat(replay).isEqualTo(Outcome.DUPLICATE_EVENT);
    assertThat(funds.lines.get(LINE).committed()).isEqualByComparingTo("40.00");
    assertThat(funds.reserved).hasSize(1);
  }

  @Test
  void theSameRequestInAnotherEventCreatesNoSecondCommitmentAndEmitsNothing() {
    line("100.00", "0.00", true);
    service.reserve(command(UUID.randomUUID(), request(REQUEST, "40.00")));

    var replay = service.reserve(command(UUID.randomUUID(), request(REQUEST, "40.00")));

    assertThat(replay).isEqualTo(Outcome.REPLAYED);
    assertThat(funds.lines.get(LINE).committed()).isEqualByComparingTo("40.00");
    assertThat(funds.commitments).hasSize(1);
    assertThat(funds.reserved).hasSize(1);
  }

  @Test
  void aRejectedRequestStaysRejectedEvenIfFundsAppearLater() {
    line("100.00", "100.00", true);
    service.reserve(command(UUID.randomUUID(), request(REQUEST, "10.00")));
    line("500.00", "100.00", true);

    var again = service.reserve(command(UUID.randomUUID(), request(REQUEST, "10.00")));

    assertThat(again).isEqualTo(Outcome.REPLAYED);
    assertThat(funds.reserved).isEmpty();
    assertThat(funds.rejected).hasSize(1);
  }

  @Test
  void anEventIdReusedWithOtherContentIsAConflictAndChangesNothing() {
    line("100.00", "0.00", true);
    var eventId = UUID.randomUUID();
    service.reserve(new ReserveFundsService.Command(eventId, "one", request(REQUEST, "10.00")));

    var outcome =
        service.reserve(
            new ReserveFundsService.Command(eventId, "other", request(UUID.randomUUID(), "10.00")));

    assertThat(outcome).isEqualTo(Outcome.EVENT_CONFLICT);
    assertThat(funds.commitments).hasSize(1);
  }

  @Test
  void anAmountThatIsNotPositiveOrExactIsRefusedBeforeAnyStateChange() {
    assertThatThrownBy(() -> request(REQUEST, "0.00")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> request(REQUEST, "-1.00"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> request(REQUEST, "1.001"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
