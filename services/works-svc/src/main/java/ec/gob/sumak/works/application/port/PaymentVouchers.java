package ec.gob.sumak.works.application.port;

import ec.gob.sumak.works.domain.PaymentVoucher;
import java.util.Optional;
import java.util.UUID;

/** Payment vouchers keyed by their saga request; every method joins the use case transaction. */
public interface PaymentVouchers {
  Optional<PaymentVoucher> findByRequest(UUID requestRef);

  /** Reads the voucher and locks its row until the transaction ends. */
  Optional<PaymentVoucher> lockByRequest(UUID requestRef);

  /**
   * @return false when the request or the certificate is already registered
   */
  boolean insert(PaymentVoucher voucher, UUID actorRef);

  /** Stores the funds decision; the row version moves from {@code version - 1}. */
  void save(PaymentVoucher voucher);
}
