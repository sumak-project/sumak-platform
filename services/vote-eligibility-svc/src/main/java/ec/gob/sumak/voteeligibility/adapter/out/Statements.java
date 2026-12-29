package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.application.port.VoteStoreException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.springframework.dao.DataAccessException;

/** Shared helpers of the JDBC adapters. */
final class Statements {
  private Statements() {}

  static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  /**
   * Runs a statement and turns a database failure into the port exception, without the cause text.
   */
  static <T> T run(Logger log, String operation, Supplier<T> statement) {
    try {
      return statement.get();
    } catch (DataAccessException failure) {
      log.atError()
          .addKeyValue("operation", operation)
          .addKeyValue("error_code", "STORE_UNAVAILABLE")
          .log("vote-eligibility store failed: {}", failure.getClass().getSimpleName());
      throw new VoteStoreException(failure);
    }
  }
}
