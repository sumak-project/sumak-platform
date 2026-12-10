package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import java.util.function.Supplier;
import reactor.core.publisher.Mono;

final class Authenticated {
  private Authenticated() {}

  /** Maps arguments only after the caller was accepted. */
  static <T> Mono<T> request(CallContext caller, Supplier<T> request) {
    return Mono.fromSupplier(
        () -> {
          caller.requireAuthenticated();
          return request.get();
        });
  }
}
