package ec.gob.sumak.works.application;

import ec.gob.sumak.works.application.port.PaymentVouchers;
import ec.gob.sumak.works.application.port.UnitOfWork;
import ec.gob.sumak.works.application.port.VoucherInbox;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies the budget's answer ({@code FundsReserved} or {@code FundsRejected}) to the voucher. In
 * one transaction: the voucher row lock, inbox dedupe by event id and the state change. A replay
 * changes nothing; an answer for an already decided voucher is stale and ignored.
 */
public final class ApplyFundsOutcomeService {
  private static final Logger LOG = LoggerFactory.getLogger(ApplyFundsOutcomeService.class);
  private static final String OPERATION = "apply_funds_outcome";

  /** The kind of answer. */
  public enum Kind {
    RESERVED,
    REJECTED
  }

  /** What happened to one received event. */
  public enum Outcome {
    APPLIED,
    /** The voucher was already decided; nothing changed. */
    STALE,
    /** The event id was already applied; nothing changed. */
    DUPLICATE_EVENT,
    /** The event id was seen with other content; nothing changed, review it. */
    EVENT_CONFLICT,
    /** No voucher has this request; nothing changed, review it. */
    UNKNOWN_REQUEST,
    /** The voucher exists but the source or the reserved amount differ; nothing changed. */
    MISMATCH
  }

  /** The received answer: reserved carries commitment and amount, rejected carries the reason. */
  public record Command(
      UUID eventId,
      String digest,
      Kind kind,
      UUID requestRef,
      UUID sourceRef,
      UUID commitmentRef,
      BigDecimal amount,
      String reasonCode) {
    public Command {
      Objects.requireNonNull(eventId, "eventId");
      Objects.requireNonNull(digest, "digest");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(requestRef, "requestRef");
      Objects.requireNonNull(sourceRef, "sourceRef");
      if (kind == Kind.RESERVED) {
        Objects.requireNonNull(commitmentRef, "commitmentRef");
        Objects.requireNonNull(amount, "amount");
      } else if (reasonCode == null || reasonCode.isBlank()) {
        throw new IllegalArgumentException("reasonCode is required");
      }
    }

    String eventType() {
      return kind == Kind.RESERVED ? "FundsReserved" : "FundsRejected";
    }
  }

  private final PaymentVouchers vouchers;
  private final VoucherInbox inbox;
  private final UnitOfWork unitOfWork;

  public ApplyFundsOutcomeService(
      PaymentVouchers vouchers, VoucherInbox inbox, UnitOfWork unitOfWork) {
    this.vouchers = vouchers;
    this.inbox = inbox;
    this.unitOfWork = unitOfWork;
  }

  public Outcome apply(Command command) {
    long started = System.nanoTime();
    LOG.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("Applying {} request_ref={}", command.eventType(), command.requestRef());
    Outcome outcome = unitOfWork.execute(() -> applyLocked(command));
    var event =
        outcome == Outcome.APPLIED || outcome == Outcome.DUPLICATE_EVENT
            ? LOG.atInfo()
            : LOG.atWarn();
    event
        .addKeyValue("operation", OPERATION)
        .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
        .log("Funds outcome {} request_ref={}", outcome, command.requestRef());
    return outcome;
  }

  private Outcome applyLocked(Command command) {
    var voucher = vouchers.lockByRequest(command.requestRef());
    if (voucher.isEmpty()) {
      return Outcome.UNKNOWN_REQUEST;
    }
    var current = voucher.get();
    if (!current.certificateRef().equals(command.sourceRef())
        || command.kind() == Kind.RESERVED
            && current.claimedAmount().compareTo(command.amount()) != 0) {
      return Outcome.MISMATCH;
    }
    switch (inbox.register(command.eventId(), command.eventType(), command.digest())) {
      case DUPLICATE -> {
        return Outcome.DUPLICATE_EVENT;
      }
      case CONFLICT -> {
        return Outcome.EVENT_CONFLICT;
      }
      case NEW -> {
        // continues below
      }
    }
    if (!current.isPending()) {
      return Outcome.STALE;
    }
    vouchers.save(
        command.kind() == Kind.RESERVED
            ? current.reserved(command.commitmentRef())
            : current.rejected(command.reasonCode()));
    return Outcome.APPLIED;
  }
}
