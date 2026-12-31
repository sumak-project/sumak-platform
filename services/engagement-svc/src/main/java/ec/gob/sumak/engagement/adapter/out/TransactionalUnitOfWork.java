package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.support.TransactionalWork;
import ec.gob.sumak.engagement.application.port.UnitOfWork;
import ec.gob.sumak.engagement.application.port.EngagementStoreException;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs a use case in one database transaction. */
final class TransactionalUnitOfWork implements UnitOfWork {
  private final TransactionalWork work;

  TransactionalUnitOfWork(TransactionTemplate transactions) {
    this.work = new TransactionalWork(transactions, EngagementStoreException::new);
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    return this.work.execute(work);
  }
}
