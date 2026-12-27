package ec.gob.sumak.works.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentVoucherTest {
  private static PaymentVoucher voucher(String amount) {
    return PaymentVoucher.register(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        new BigDecimal(amount));
  }

  @Test
  void aNewVoucherWaitsForFundsAtVersionOne() {
    var voucher = voucher("125.5");

    assertThat(voucher.state()).isEqualTo(VoucherState.PENDING_FUNDS);
    assertThat(voucher.version()).isEqualTo(1);
    assertThat(voucher.claimedAmount()).isEqualTo(new BigDecimal("125.50"));
    assertThat(voucher.commitmentRef()).isNull();
  }

  @Test
  void theAmountMustBePositiveWithAtMostTwoDecimals() {
    assertThatThrownBy(() -> voucher("0")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> voucher("-1.00")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> voucher("1.005")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> voucher("10000000000000000"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(voucher("1.500").claimedAmount()).isEqualTo(new BigDecimal("1.50"));
  }

  @Test
  void reservingKeepsTheCommitmentAndBumpsTheVersion() {
    var commitment = UUID.randomUUID();

    var reserved = voucher("10.00").reserved(commitment);

    assertThat(reserved.state()).isEqualTo(VoucherState.FUNDS_RESERVED);
    assertThat(reserved.commitmentRef()).isEqualTo(commitment);
    assertThat(reserved.version()).isEqualTo(2);
  }

  @Test
  void rejectingKeepsTheReason() {
    var rejected = voucher("10.00").rejected("INSUFFICIENT_FUNDS");

    assertThat(rejected.state()).isEqualTo(VoucherState.FUNDS_REJECTED);
    assertThat(rejected.reasonCode()).isEqualTo("INSUFFICIENT_FUNDS");
  }

  @Test
  void aDecidedVoucherCannotBeDecidedAgain() {
    var reserved = voucher("10.00").reserved(UUID.randomUUID());

    assertThat(reserved.isPending()).isFalse();
    assertThatThrownBy(() -> reserved.rejected("X")).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> reserved.reserved(UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void sameRequestComparesTheRegisteredFieldsOnly() {
    var first = voucher("10.00");
    var again =
        PaymentVoucher.register(
            first.certificateRef(),
            first.workRef(),
            first.lineRef(),
            first.requestRef(),
            new BigDecimal("10"));

    assertThat(first.sameRequestAs(again)).isTrue();
    assertThat(first.sameRequestAs(voucher("10.00"))).isFalse();
  }
}
