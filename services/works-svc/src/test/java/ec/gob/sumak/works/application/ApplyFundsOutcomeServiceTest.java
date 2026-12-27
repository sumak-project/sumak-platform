package ec.gob.sumak.works.application;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Command;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Kind;
import ec.gob.sumak.works.application.ApplyFundsOutcomeService.Outcome;
import ec.gob.sumak.works.domain.PaymentVoucher;
import ec.gob.sumak.works.domain.VoucherState;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ApplyFundsOutcomeServiceTest {
  private final InMemoryWorks unit = new InMemoryWorks();
  private final InMemoryVouchers vouchers = new InMemoryVouchers();
  private final ApplyFundsOutcomeService service =
      new ApplyFundsOutcomeService(vouchers, vouchers, unit);
  private final PaymentVoucher pending = pendingVoucher();

  private PaymentVoucher pendingVoucher() {
    var voucher =
        PaymentVoucher.register(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            new BigDecimal("40.00"));
    vouchers.save(voucher);
    return voucher;
  }

  private Command reserved(UUID event, String digest, UUID commitment, String amount) {
    return new Command(
        event,
        digest,
        Kind.RESERVED,
        pending.requestRef(),
        pending.certificateRef(),
        commitment,
        new BigDecimal(amount),
        null);
  }

  private Command rejected(UUID event, String digest) {
    return new Command(
        event,
        digest,
        Kind.REJECTED,
        pending.requestRef(),
        pending.certificateRef(),
        null,
        null,
        "INSUFFICIENT_FUNDS");
  }

  private PaymentVoucher stored() {
    return vouchers.byRequest.get(pending.requestRef());
  }

  @Test
  void aReservationMarksTheVoucherReserved() {
    var commitment = UUID.randomUUID();

    var outcome = service.apply(reserved(UUID.randomUUID(), "d1", commitment, "40.00"));

    assertThat(outcome).isEqualTo(Outcome.APPLIED);
    assertThat(stored().state()).isEqualTo(VoucherState.FUNDS_RESERVED);
    assertThat(stored().commitmentRef()).isEqualTo(commitment);
    assertThat(stored().version()).isEqualTo(2);
  }

  @Test
  void aRejectionMarksTheVoucherRejectedWithItsReason() {
    assertThat(service.apply(rejected(UUID.randomUUID(), "d1"))).isEqualTo(Outcome.APPLIED);

    assertThat(stored().state()).isEqualTo(VoucherState.FUNDS_REJECTED);
    assertThat(stored().reasonCode()).isEqualTo("INSUFFICIENT_FUNDS");
  }

  @Test
  void replayingTheSameEventHasNoSecondEffect() {
    var event = UUID.randomUUID();
    var commitment = UUID.randomUUID();
    service.apply(reserved(event, "d1", commitment, "40.00"));

    assertThat(service.apply(reserved(event, "d1", commitment, "40.00")))
        .isEqualTo(Outcome.DUPLICATE_EVENT);
    assertThat(stored().version()).isEqualTo(2);
  }

  @Test
  void anEventIdReusedWithOtherContentIsAConflict() {
    var event = UUID.randomUUID();
    service.apply(reserved(event, "d1", UUID.randomUUID(), "40.00"));

    assertThat(service.apply(rejected(event, "d2"))).isEqualTo(Outcome.EVENT_CONFLICT);
    assertThat(stored().state()).isEqualTo(VoucherState.FUNDS_RESERVED);
  }

  @Test
  void aStaleOutcomeForADecidedVoucherChangesNothing() {
    service.apply(reserved(UUID.randomUUID(), "d1", UUID.randomUUID(), "40.00"));

    assertThat(service.apply(rejected(UUID.randomUUID(), "d2"))).isEqualTo(Outcome.STALE);
    assertThat(stored().state()).isEqualTo(VoucherState.FUNDS_RESERVED);
    assertThat(stored().version()).isEqualTo(2);
  }

  @Test
  void anUnknownRequestIsReportedAndNotRecordedInTheInbox() {
    var unknown =
        new Command(
            UUID.randomUUID(),
            "d1",
            Kind.REJECTED,
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            null,
            "LINE_NOT_FOUND");

    assertThat(service.apply(unknown)).isEqualTo(Outcome.UNKNOWN_REQUEST);
    assertThat(vouchers.inbox).isEmpty();
  }

  @Test
  void aMismatchingSourceOrAmountIsReportedWithoutChange() {
    var otherSource =
        new Command(
            UUID.randomUUID(),
            "d1",
            Kind.REJECTED,
            pending.requestRef(),
            UUID.randomUUID(),
            null,
            null,
            "LINE_NOT_FOUND");

    assertThat(service.apply(otherSource)).isEqualTo(Outcome.MISMATCH);
    assertThat(service.apply(reserved(UUID.randomUUID(), "d2", UUID.randomUUID(), "41.00")))
        .isEqualTo(Outcome.MISMATCH);
    assertThat(stored().state()).isEqualTo(VoucherState.PENDING_FUNDS);
  }
}
