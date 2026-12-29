package ec.gob.sumak.budget.adapter.out;

import ec.gob.sumak.budget.application.port.BudgetStoreException;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.support.TransactionalWork;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs a use case in one database transaction. */
final class TransactionalUnitOfWork implements UnitOfWork {
  private final TransactionalWork work;

  TransactionalUnitOfWork(TransactionTemplate transactions) {
    this.work = new TransactionalWork(transactions, BudgetStoreException::new);
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    return this.work.execute(work);
  }
}
