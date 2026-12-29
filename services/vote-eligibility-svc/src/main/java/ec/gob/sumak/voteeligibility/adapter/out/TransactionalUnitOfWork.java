package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.support.TransactionalWork;
import ec.gob.sumak.voteeligibility.application.port.UnitOfWork;
import ec.gob.sumak.voteeligibility.application.port.VoteStoreException;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs a use case in one database transaction. */
final class TransactionalUnitOfWork implements UnitOfWork {
  private final TransactionalWork work;

  TransactionalUnitOfWork(TransactionTemplate transactions) {
    this.work = new TransactionalWork(transactions, VoteStoreException::new);
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    return this.work.execute(work);
  }
}
