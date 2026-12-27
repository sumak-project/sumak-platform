package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.port.FundsCommitments;
import ec.gob.sumak.budget.application.port.FundsInbox;
import ec.gob.sumak.budget.application.port.FundsLines;
import ec.gob.sumak.budget.application.port.FundsOutbox;
import ec.gob.sumak.budget.application.port.FundsRejected;
import ec.gob.sumak.budget.application.port.FundsReserved;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.budget.domain.FundsCommitment;
import ec.gob.sumak.budget.domain.FundsRequest;
import ec.gob.sumak.budget.domain.FundsState;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Funds reservation step of the choreographed saga (ADR-0010). In one transaction: inbox dedupe by
 * event id, one decision per request, the line row lock, the commitment and the outcome event in
 * the outbox. A replay of the event or of the request changes and emits nothing.
 */
public final class ReserveFundsService {
  private static final Logger LOG = LoggerFactory.getLogger(ReserveFundsService.class);
  private static final String OPERATION = "reserve_funds";
  public static final String REQUEST_EVENT = "PaymentVoucherRegistered";

  /** What happened to one received event. */
  public enum Outcome {
    RESERVED,
    REJECTED,
    /** The request was already decided by another event; nothing changed. */
    REPLAYED,
    /** The event id was already applied; nothing changed. */
    DUPLICATE_EVENT,
    /** The event id was seen with other content; nothing changed, review it. */
    EVENT_CONFLICT
  }

  /** The received event: its id, the digest of its bytes and the request it carries. */
  public record Command(UUID eventId, String digest, FundsRequest request) {
    public Command {
      Objects.requireNonNull(eventId, "eventId");
      Objects.requireNonNull(digest, "digest");
      Objects.requireNonNull(request, "request");
    }
  }

  private final FundsInbox inbox;
  private final FundsLines lines;
  private final FundsCommitments commitments;
  private final FundsOutbox outbox;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final Supplier<UUID> ids;

  public ReserveFundsService(
      FundsInbox inbox,
      FundsLines lines,
      FundsCommitments commitments,
      FundsOutbox outbox,
      UnitOfWork unitOfWork,
      Clock clock,
      Supplier<UUID> ids) {
    this.inbox = inbox;
    this.lines = lines;
    this.commitments = commitments;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.ids = ids;
  }

  public Outcome reserve(Command command) {
    long started = System.nanoTime();
    var request = command.request();
    LOG.atDebug()
        .addKeyValue("operation", OPERATION)
        .log("Reserving request_ref={} event_id={}", request.requestRef(), command.eventId());
    Outcome outcome = unitOfWork.execute(() -> apply(command));
    var event = outcome == Outcome.EVENT_CONFLICT ? LOG.atWarn() : LOG.atInfo();
    event
        .addKeyValue("operation", OPERATION)
        .addKeyValue("duration_ms", (System.nanoTime() - started) / 1_000_000)
        .log("Funds request {} request_ref={}", outcome, request.requestRef());
    return outcome;
  }

  private Outcome apply(Command command) {
    var request = command.request();
    switch (inbox.register(command.eventId(), REQUEST_EVENT, command.digest())) {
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
    if (commitments.findByRequest(request.requestRef()).isPresent()) {
      return Outcome.REPLAYED;
    }
    var decision = request.decide(lines.lockLine(request.lineRef()), ids.get());
    if (!commitments.insert(decision)) {
      return Outcome.REPLAYED;
    }
    if (decision.state() == FundsState.RESERVED) {
      lines.commit(decision.lineRef(), decision.amount());
      outbox.add(reserved(decision));
      return Outcome.RESERVED;
    }
    outbox.add(rejected(decision));
    return Outcome.REJECTED;
  }

  private FundsReserved reserved(FundsCommitment decision) {
    return new FundsReserved(
        ids.get(),
        clock.instant(),
        decision.requestRef(),
        decision.sourceKind(),
        decision.sourceRef(),
        decision.commitmentRef(),
        decision.amount(),
        decision.version());
  }

  private FundsRejected rejected(FundsCommitment decision) {
    return new FundsRejected(
        ids.get(),
        clock.instant(),
        decision.requestRef(),
        decision.sourceKind(),
        decision.sourceRef(),
        decision.reason().name(),
        decision.version());
  }
}
