package ec.gob.sumak.notification.application.port;

import java.util.function.Supplier;

/** Runs the work in one local transaction: a thrown exception rolls everything back. */
public interface UnitOfWork {
  <T> T inTransaction(Supplier<T> work);
}
