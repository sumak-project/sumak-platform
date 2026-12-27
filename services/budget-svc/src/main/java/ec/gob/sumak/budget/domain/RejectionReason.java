package ec.gob.sumak.budget.domain;

/** Why a funds request was refused; the code travels in {@code FundsRejected}. */
public enum RejectionReason {
  INSUFFICIENT_FUNDS,
  LINE_NOT_FOUND,
  LINE_NOT_PUBLISHED
}
