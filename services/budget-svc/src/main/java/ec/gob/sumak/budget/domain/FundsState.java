package ec.gob.sumak.budget.domain;

/** Outcome of a funds request; a decided request never changes state. */
public enum FundsState {
  RESERVED,
  REJECTED
}
