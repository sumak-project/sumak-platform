package ec.gob.sumak.budget.application.port;

import ec.gob.sumak.budget.domain.LineBalance;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

public interface FundsLines {
  /** Reads the line and holds its row lock until the transaction ends. */
  Optional<LineBalance> lockLine(UUID lineRef);

  /** Adds {@code amount} to the committed total of a line locked by this transaction. */
  void commit(UUID lineRef, BigDecimal amount);
}
