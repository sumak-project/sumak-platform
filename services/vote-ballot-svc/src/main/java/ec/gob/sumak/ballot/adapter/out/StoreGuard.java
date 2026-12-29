package ec.gob.sumak.ballot.adapter.out;

import ec.gob.sumak.ballot.application.port.BallotStoreException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.springframework.dao.DataAccessException;

/** Turns a database failure into the port exception, logging only the failure type. */
final class StoreGuard {
  private final Logger log;

  StoreGuard(Logger log) {
    this.log = log;
  }

  <T> T call(String operation, Supplier<T> statement) {
    try {
      return statement.get();
    } catch (DataAccessException failure) {
      log.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("ballot store failed: {}", failure.getClass().getSimpleName());
      throw new BallotStoreException(failure);
    }
  }
}
