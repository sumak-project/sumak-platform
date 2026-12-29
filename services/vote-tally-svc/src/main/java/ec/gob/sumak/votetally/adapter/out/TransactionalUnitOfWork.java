package ec.gob.sumak.votetally.adapter.out;

import ec.gob.sumak.support.TransactionalWork;
import ec.gob.sumak.votetally.application.port.TallyStoreException;
import ec.gob.sumak.votetally.application.port.UnitOfWork;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs a use case in one database transaction. */
final class TransactionalUnitOfWork implements UnitOfWork {
  private final TransactionalWork work;

  TransactionalUnitOfWork(TransactionTemplate transactions) {
    this.work = new TransactionalWork(transactions, TallyStoreException::new);
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    return this.work.execute(work);
  }
}
