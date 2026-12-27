package ec.gob.sumak.budget.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * The decision on one funds request, kept so a replayed request gets the same answer. Only a {@code
 * RESERVED} row counts against the line. {@code reason} is set exactly when rejected.
 */
public record FundsCommitment(
    UUID commitmentRef,
    UUID requestRef,
    UUID lineRef,
    String sourceKind,
    UUID sourceRef,
    BigDecimal amount,
    FundsState state,
    RejectionReason reason,
    long version) {
  public FundsCommitment {
    Objects.requireNonNull(commitmentRef, "commitmentRef");
    Objects.requireNonNull(requestRef, "requestRef");
    Objects.requireNonNull(state, "state");
    if ((state == FundsState.REJECTED) != (reason != null)) {
      throw new IllegalArgumentException("reason is set exactly when the request is rejected");
    }
  }

  static FundsCommitment reserved(FundsRequest request, UUID commitmentRef) {
    return of(request, commitmentRef, FundsState.RESERVED, null);
  }

  static FundsCommitment rejected(FundsRequest request, UUID commitmentRef, RejectionReason why) {
    return of(request, commitmentRef, FundsState.REJECTED, why);
  }

  private static FundsCommitment of(
      FundsRequest request, UUID commitmentRef, FundsState state, RejectionReason reason) {
    return new FundsCommitment(
        commitmentRef,
        request.requestRef(),
        request.lineRef(),
        request.sourceKind(),
        request.sourceRef(),
        request.amount(),
        state,
        reason,
        1);
  }
}
