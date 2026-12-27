package ec.gob.sumak.budget.application.port;

import ec.gob.sumak.budget.domain.FiscalYear;
import java.util.Optional;
import java.util.UUID;

public interface FiscalYears {
  /** Reads the fiscal year and locks its row until the transaction ends. */
  Optional<FiscalYear> lockYear(UUID id);

  /**
   * @return false when the calendar year already exists
   */
  boolean insert(FiscalYear year);

  /** Stores the closed state of a year locked in this transaction. */
  void saveClosed(FiscalYear closed);
}
