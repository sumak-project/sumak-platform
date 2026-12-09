package ec.gob.sumak.identity.infrastructure.grpc;

import ec.gob.sumak.logging.CorrelationId;
import io.grpc.ForwardingServerCall.SimpleForwardingServerCall;
import io.grpc.ForwardingServerCallListener.SimpleForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;

/**
 * Sets the {@code correlation_id} MDC entry for every callback of a call and returns it in the
 * response headers. A missing or malformed inbound id is replaced by a generated one; the MDC is
 * restored after each callback because gRPC executor threads are reused.
 */
final class CorrelationIdInterceptor implements ServerInterceptor {
  static final Metadata.Key<String> HEADER =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);

  @Override
  public <Q, R> ServerCall.Listener<Q> interceptCall(
      ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
    try (var scope = CorrelationId.open(headers.get(HEADER))) {
      String id = scope.id();
      var echoing =
          new SimpleForwardingServerCall<Q, R>(call) {
            @Override
            public void sendHeaders(Metadata responseHeaders) {
              responseHeaders.put(HEADER, id);
              super.sendHeaders(responseHeaders);
            }
          };
      return new Scoped<>(next.startCall(echoing, headers), id);
    }
  }

  private static final class Scoped<Q> extends SimpleForwardingServerCallListener<Q> {
    private final String id;

    Scoped(ServerCall.Listener<Q> delegate, String id) {
      super(delegate);
      this.id = id;
    }

    @Override
    public void onMessage(Q message) {
      try (var scope = CorrelationId.open(id)) {
        super.onMessage(message);
      }
    }

    @Override
    public void onHalfClose() {
      try (var scope = CorrelationId.open(id)) {
        super.onHalfClose();
      }
    }

    @Override
    public void onCancel() {
      try (var scope = CorrelationId.open(id)) {
        super.onCancel();
      }
    }

    @Override
    public void onComplete() {
      try (var scope = CorrelationId.open(id)) {
        super.onComplete();
      }
    }

    @Override
    public void onReady() {
      try (var scope = CorrelationId.open(id)) {
        super.onReady();
      }
    }
  }
}
