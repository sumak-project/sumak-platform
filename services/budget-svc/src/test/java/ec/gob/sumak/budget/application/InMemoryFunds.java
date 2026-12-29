package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.port.FundsCommitments;
import ec.gob.sumak.budget.application.port.FundsInbox;
import ec.gob.sumak.budget.application.port.FundsLines;
import ec.gob.sumak.budget.application.port.FundsOutbox;
import ec.gob.sumak.budget.application.port.FundsRejected;
import ec.gob.sumak.budget.application.port.FundsReserved;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.budget.domain.FundsCommitment;
import ec.gob.sumak.budget.domain.LineBalance;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Synthetic in-memory ports of the funds saga; transactions are proven by the integration test. */
final class InMemoryFunds
    implements FundsInbox, FundsLines, FundsCommitments, FundsOutbox, UnitOfWork {
  final Map<UUID, String> inbox = new HashMap<>();
  final Map<UUID, LineBalance> lines = new HashMap<>();
  final Map<UUID, FundsCommitment> commitments = new HashMap<>();
  final List<FundsReserved> reserved = new ArrayList<>();
  final List<FundsRejected> rejected = new ArrayList<>();

  @Override
  public Receipt register(UUID eventId, String eventType, String digest) {
    var seen = inbox.putIfAbsent(eventId, digest);
    if (seen == null) {
      return Receipt.NEW;
    }
    return seen.equals(digest) ? Receipt.DUPLICATE : Receipt.CONFLICT;
  }

  @Override
  public Optional<LineBalance> lockLine(UUID lineRef) {
    return Optional.ofNullable(lines.get(lineRef));
  }

  @Override
  public void commit(UUID lineRef, BigDecimal amount) {
    var line = lines.get(lineRef);
    lines.put(
        lineRef,
        new LineBalance(lineRef, line.codified(), line.committed().add(amount), line.published()));
  }

  @Override
  public Optional<FundsCommitment> findByRequest(UUID requestRef) {
    return Optional.ofNullable(commitments.get(requestRef));
  }

  @Override
  public boolean insert(FundsCommitment commitment) {
    return commitments.putIfAbsent(commitment.requestRef(), commitment) == null;
  }

  @Override
  public void add(FundsReserved event) {
    reserved.add(event);
  }

  @Override
  public void add(FundsRejected event) {
    rejected.add(event);
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    return work.get();
  }
}
