package ec.gob.sumak.works.domain;

/** Funds state of a payment voucher: it starts pending and is decided once by the budget. */
public enum VoucherState {
  PENDING_FUNDS,
  FUNDS_RESERVED,
  FUNDS_REJECTED
}
