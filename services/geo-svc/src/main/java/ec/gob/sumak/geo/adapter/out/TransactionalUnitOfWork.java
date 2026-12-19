package ec.gob.sumak.geo.adapter.out;

import ec.gob.sumak.geo.application.port.UnitOfWork;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;

/** One local PostgreSQL transaction per unit of work; a thrown exception rolls it back. */
final class TransactionalUnitOfWork implements UnitOfWork {
  private final TransactionTemplate template;

  TransactionalUnitOfWork(TransactionTemplate template) {
    this.template = template;
  }

  @Override
  public <T> T inTransaction(Supplier<T> work) {
    return template.execute(status -> work.get());
  }
}
