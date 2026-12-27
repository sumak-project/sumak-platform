package ec.gob.sumak.budget.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A request to reserve funds on one budget line. The amount is a positive exact USD value with at
 * most two decimals. {@code requestRef} identifies the request across the whole saga.
 */
public record FundsRequest(
    UUID requestRef, String sourceKind, UUID sourceRef, UUID lineRef, BigDecimal amount) {
  private static final int MAX_KIND = 40;

  public FundsRequest {
    Objects.requireNonNull(requestRef, "requestRef");
    Objects.requireNonNull(sourceRef, "sourceRef");
    Objects.requireNonNull(lineRef, "lineRef");
    if (sourceKind == null || sourceKind.isBlank() || sourceKind.length() > MAX_KIND) {
      throw new IllegalArgumentException("sourceKind is invalid");
    }
    amount = BudgetAmounts.normalize(amount, "amount");
    if (amount.signum() <= 0) {
      throw new IllegalArgumentException("amount must be positive");
    }
  }

  /** Decides against the locked balance of the line; it never changes the balance itself. */
  public FundsCommitment decide(Optional<LineBalance> balance, UUID commitmentRef) {
    if (balance.isEmpty()) {
      return FundsCommitment.rejected(this, commitmentRef, RejectionReason.LINE_NOT_FOUND);
    }
    var line = balance.get();
    if (!line.published()) {
      return FundsCommitment.rejected(this, commitmentRef, RejectionReason.LINE_NOT_PUBLISHED);
    }
    if (line.available().compareTo(amount) < 0) {
      return FundsCommitment.rejected(this, commitmentRef, RejectionReason.INSUFFICIENT_FUNDS);
    }
    return FundsCommitment.reserved(this, commitmentRef);
  }
}
