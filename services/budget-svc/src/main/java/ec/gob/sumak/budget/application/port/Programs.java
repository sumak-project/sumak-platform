package ec.gob.sumak.budget.application.port;

import ec.gob.sumak.budget.domain.BudgetProgram;
import java.util.Optional;
import java.util.UUID;

public interface Programs {
  Optional<BudgetProgram> findProgram(UUID id);

  /**
   * @return false when the code already exists in the fiscal year
   */
  boolean insert(BudgetProgram program);
}
