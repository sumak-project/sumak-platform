package ec.gob.sumak.works.application.port;

/** Write side of the outbox for the voucher fact; it joins the transaction of the registration. */
public interface VoucherOutbox {
  void add(PaymentVoucherRegistered event);
}
