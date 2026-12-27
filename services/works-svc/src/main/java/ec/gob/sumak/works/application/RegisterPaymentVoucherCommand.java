package ec.gob.sumak.works.application;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** {@code requestRef} is the idempotency key: it identifies the claim in the whole saga. */
public record RegisterPaymentVoucherCommand(
    UUID certificateRef, UUID workRef, UUID lineRef, UUID requestRef, BigDecimal claimedAmount) {
  public RegisterPaymentVoucherCommand {
    Objects.requireNonNull(certificateRef, "certificateRef");
    Objects.requireNonNull(workRef, "workRef");
    Objects.requireNonNull(lineRef, "lineRef");
    Objects.requireNonNull(requestRef, "requestRef");
    Objects.requireNonNull(claimedAmount, "claimedAmount");
  }
}
