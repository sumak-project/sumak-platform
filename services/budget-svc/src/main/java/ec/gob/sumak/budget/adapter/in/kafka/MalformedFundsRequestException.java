package ec.gob.sumak.budget.adapter.in.kafka;

/** The record is not a valid {@code PaymentVoucherRegistered}; the message never echoes content. */
final class MalformedFundsRequestException extends Exception {
  private static final long serialVersionUID = 1L;

  MalformedFundsRequestException(String message) {
    super(message);
  }
}
