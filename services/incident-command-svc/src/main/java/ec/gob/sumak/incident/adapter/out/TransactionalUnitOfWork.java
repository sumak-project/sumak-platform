package ec.gob.sumak.incident.adapter.out;

import ec.gob.sumak.incident.application.port.UnitOfWork;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;

/** Spring transaction around the use case. */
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
