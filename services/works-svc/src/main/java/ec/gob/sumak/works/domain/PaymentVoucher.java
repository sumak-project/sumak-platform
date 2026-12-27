package ec.gob.sumak.works.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * A claim of payment on a published work (the certificate of the funds saga). {@code requestRef}
 * identifies the claim across services. The amount is exact USD, positive, with at most two
 * decimals. The budget decides the funds once: a decided voucher never changes state again. {@code
 * commitmentRef} is set only when reserved and {@code reasonCode} only when rejected.
 */
public record PaymentVoucher(
    UUID certificateRef,
    UUID workRef,
    UUID lineRef,
    UUID requestRef,
    BigDecimal claimedAmount,
    VoucherState state,
    UUID commitmentRef,
    String reasonCode,
    long version) {
  private static final BigDecimal LIMIT = new BigDecimal("10000000000000000");
  private static final int MAX_REASON = 40;

  public PaymentVoucher {
    Objects.requireNonNull(certificateRef, "certificateRef");
    Objects.requireNonNull(workRef, "workRef");
    Objects.requireNonNull(lineRef, "lineRef");
    Objects.requireNonNull(requestRef, "requestRef");
    Objects.requireNonNull(state, "state");
    claimedAmount = normalize(claimedAmount);
    if (version < 1) {
      throw new IllegalArgumentException("version must be positive");
    }
  }

  /** A new voucher waiting for the budget to decide on its funds. */
  public static PaymentVoucher register(
      UUID certificateRef, UUID workRef, UUID lineRef, UUID requestRef, BigDecimal claimedAmount) {
    return new PaymentVoucher(
        certificateRef,
        workRef,
        lineRef,
        requestRef,
        claimedAmount,
        VoucherState.PENDING_FUNDS,
        null,
        null,
        1);
  }

  public boolean isPending() {
    return state == VoucherState.PENDING_FUNDS;
  }

  /** The budget reserved the funds. */
  public PaymentVoucher reserved(UUID commitment) {
    requirePending();
    return new PaymentVoucher(
        certificateRef,
        workRef,
        lineRef,
        requestRef,
        claimedAmount,
        VoucherState.FUNDS_RESERVED,
        Objects.requireNonNull(commitment, "commitmentRef"),
        null,
        version + 1);
  }

  /** The budget refused the funds for {@code reason}. */
  public PaymentVoucher rejected(String reason) {
    requirePending();
    if (reason == null || reason.isBlank() || reason.length() > MAX_REASON) {
      throw new IllegalArgumentException("reasonCode is invalid");
    }
    return new PaymentVoucher(
        certificateRef,
        workRef,
        lineRef,
        requestRef,
        claimedAmount,
        VoucherState.FUNDS_REJECTED,
        null,
        reason,
        version + 1);
  }

  /** True when {@code other} claims the same thing; state and version are not compared. */
  public boolean sameRequestAs(PaymentVoucher other) {
    return certificateRef.equals(other.certificateRef)
        && workRef.equals(other.workRef)
        && lineRef.equals(other.lineRef)
        && requestRef.equals(other.requestRef)
        && claimedAmount.compareTo(other.claimedAmount) == 0;
  }

  private void requirePending() {
    if (!isPending()) {
      throw new IllegalStateException("voucher funds were already decided");
    }
  }

  private static BigDecimal normalize(BigDecimal value) {
    Objects.requireNonNull(value, "claimedAmount");
    if (value.signum() <= 0 || value.compareTo(LIMIT) >= 0) {
      throw new IllegalArgumentException("claimedAmount is out of range");
    }
    if (value.stripTrailingZeros().scale() > 2) {
      throw new IllegalArgumentException("claimedAmount has more than two decimals");
    }
    return value.setScale(2, RoundingMode.UNNECESSARY);
  }
}
