package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.port.BallotStoreException;
import ec.gob.sumak.ballot.application.port.UnitOfWork;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs a use case in one database transaction. */
public final class TransactionalUnitOfWork implements UnitOfWork {
  private static final Logger LOG = LoggerFactory.getLogger(TransactionalUnitOfWork.class);

  private final TransactionTemplate transactions;

  public TransactionalUnitOfWork(TransactionTemplate transactions) {
    this.transactions = transactions;
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    try {
      return transactions.execute(status -> work.get());
    } catch (DataAccessException | TransactionException failure) {
      LOG.atError()
          .addKeyValue("operation", "transaction")
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("transaction failed: {}", failure.getClass().getSimpleName());
      throw new BallotStoreException(failure);
    }
  }
}
