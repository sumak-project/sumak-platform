package ec.gob.sumak.budget.application.port;

import ec.gob.sumak.budget.domain.BudgetLine;

public interface BudgetLines {
  /**
   * @return false when the version already has a line for the same program, classifier item and
   *     funding source
   */
  boolean insert(BudgetLine line);
}
