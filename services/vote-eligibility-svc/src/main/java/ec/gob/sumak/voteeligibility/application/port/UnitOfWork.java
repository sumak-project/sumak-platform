package ec.gob.sumak.voteeligibility.application.port;

import java.util.function.Supplier;

/** One local transaction: it commits when {@code work} returns and rolls back when it throws. */
public interface UnitOfWork {
  <T> T execute(Supplier<T> work);
}
