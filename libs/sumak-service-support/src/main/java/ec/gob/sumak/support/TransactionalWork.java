package ec.gob.sumak.support;

import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs a unit of work in one database transaction. A database or transaction failure is logged
 * without its message and rethrown as the owning service's store exception (SCRUM-366).
 */
public final class TransactionalWork {
  private static final Logger LOG = LoggerFactory.getLogger(TransactionalWork.class);

  private final TransactionTemplate transactions;
  private final Function<Exception, RuntimeException> storeFailure;

  public TransactionalWork(
      TransactionTemplate transactions, Function<Exception, RuntimeException> storeFailure) {
    this.transactions = transactions;
    this.storeFailure = storeFailure;
  }

  public <T> T execute(Supplier<T> work) {
    try {
      return transactions.execute(status -> work.get());
    } catch (DataAccessException | TransactionException failure) {
      LOG.atError()
          .addKeyValue("operation", "transaction")
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("transaction failed: {}", failure.getClass().getSimpleName());
      throw storeFailure.apply(failure);
    }
  }
}
