package ec.gob.sumak.votetally.adapter.out;

import ec.gob.sumak.votetally.application.port.TallyStoreException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.springframework.dao.DataAccessException;

/** Helpers shared by the JDBC adapters of vote-tally-svc. */
final class Statements {
  private Statements() {}

  static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  /** Runs one statement; a database failure becomes the port exception and drops the cause text. */
  static <T> T run(Logger log, String operation, Supplier<T> statement) {
    try {
      return statement.get();
    } catch (DataAccessException failure) {
      throw unavailable(log, operation, failure);
    }
  }

  private static TallyStoreException unavailable(
      Logger log, String operation, DataAccessException failure) {
    log.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORE_UNAVAILABLE")
        .log("vote-tally store failed: {}", failure.getClass().getSimpleName());
    return new TallyStoreException(failure);
  }
}
