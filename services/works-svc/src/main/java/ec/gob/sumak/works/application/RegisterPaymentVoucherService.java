package ec.gob.sumak.works.application;

import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.PaymentVoucherRegistered;
import ec.gob.sumak.works.application.port.PaymentVouchers;
import ec.gob.sumak.works.application.port.UnitOfWork;
import ec.gob.sumak.works.application.port.VoucherOutbox;
import ec.gob.sumak.works.application.port.WorkRepository;
import ec.gob.sumak.works.domain.PaymentVoucher;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers a payment voucher on a published work and emits {@code PaymentVoucherRegistered}; the
 * budget answers asynchronously (ADR-0010). The voucher and the event commit in one transaction.
 * The work row is locked first; {@code requestRef} is the idempotency key.
 */
public final class RegisterPaymentVoucherService {
  private static final Logger LOG = LoggerFactory.getLogger(RegisterPaymentVoucherService.class);
  private static final String OPERATION = "register_payment_voucher";

  private final WorkRepository works;
  private final PaymentVouchers vouchers;
  private final VoucherOutbox outbox;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final Supplier<UUID> ids;

  public RegisterPaymentVoucherService(
      WorkRepository works,
      PaymentVouchers vouchers,
      VoucherOutbox outbox,
      UnitOfWork unitOfWork,
      Clock clock,
      Supplier<UUID> ids) {
    this.works = works;
    this.vouchers = vouchers;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.ids = ids;
  }

  /** {@code caller} must already hold the publisher role; its scope is checked here. */
  public VoucherResult register(RegisterPaymentVoucherCommand command, Caller caller) {
    var voucher =
        PaymentVoucher.register(
            command.certificateRef(),
            command.workRef(),
            command.lineRef(),
            command.requestRef(),
            command.claimedAmount());
    return unitOfWork.execute(() -> registerLocked(voucher, caller));
  }

  private VoucherResult registerLocked(PaymentVoucher voucher, Caller caller) {
    var work = works.lock(voucher.workRef()).orElseThrow(WorkNotFoundException::new);
    AuthorizeWorksAccessService.requireScope(caller, work);
    var prior = vouchers.findByRequest(voucher.requestRef());
    if (prior.isPresent()) {
      return replay(prior.get(), voucher);
    }
    work.requirePublished();
    if (!vouchers.insert(voucher, caller.accountRef())) {
      return replay(
          vouchers
              .findByRequest(voucher.requestRef())
              .orElseThrow(IdempotencyConflictException::new),
          voucher);
    }
    outbox.add(
        new PaymentVoucherRegistered(
            ids.get(),
            clock.instant().truncatedTo(ChronoUnit.MICROS),
            voucher.certificateRef(),
            voucher.workRef(),
            voucher.lineRef(),
            voucher.requestRef(),
            voucher.claimedAmount(),
            voucher.version()));
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log(
            "voucher {} registered for work {} request_ref={}",
            voucher.certificateRef(),
            voucher.workRef(),
            voucher.requestRef());
    return result(voucher);
  }

  private static VoucherResult replay(PaymentVoucher stored, PaymentVoucher requested) {
    if (!stored.sameRequestAs(requested)) {
      LOG.atWarn()
          .addKeyValue("operation", OPERATION)
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("request_ref {} reused with another voucher", requested.requestRef());
      throw new IdempotencyConflictException();
    }
    LOG.atInfo()
        .addKeyValue("operation", OPERATION)
        .log("request_ref {} replayed", requested.requestRef());
    return result(stored);
  }

  private static VoucherResult result(PaymentVoucher voucher) {
    return new VoucherResult(
        voucher.certificateRef(), voucher.requestRef(), voucher.state(), voucher.version());
  }
}
