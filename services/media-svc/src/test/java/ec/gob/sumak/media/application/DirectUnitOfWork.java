package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.UnitOfWork;
import java.util.function.Supplier;

final class DirectUnitOfWork implements UnitOfWork {
  @Override
  public <T> T execute(Supplier<T> work) {
    return work.get();
  }
}
