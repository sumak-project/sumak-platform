package ec.gob.sumak.incident.application.port;

import java.util.function.Supplier;

/** Runs the work in one local transaction. */
public interface UnitOfWork {
  <T> T inTransaction(Supplier<T> work);
}
