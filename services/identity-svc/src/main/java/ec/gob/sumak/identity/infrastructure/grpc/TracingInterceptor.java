package ec.gob.sumak.identity.infrastructure.grpc;

import ec.gob.sumak.observability.SumakObservability;
import io.grpc.ForwardingServerCall.SimpleForwardingServerCall;
import io.grpc.ForwardingServerCallListener.SimpleForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound gRPC span (SERVER kind) continuing the caller's W3C {@code traceparent}. Every callback
 * runs with the span current and {@code trace_id}/{@code span_id} in the MDC, so service logs are
 * correlated. Only the method descriptor and the final gRPC status code are recorded: never headers
 * (the bearer token travels there), messages or exception text. Must be registered after the
 * correlation interceptor in call order so {@code correlation_id} is already in the MDC when the
 * span starts.
 */
final class TracingInterceptor implements ServerInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(TracingInterceptor.class);

  private static final TextMapGetter<Metadata> GETTER =
      new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Metadata carrier) {
          return carrier.keys();
        }

        @Override
        public String get(Metadata carrier, String key) {
          if (carrier == null || key == null) {
            return null;
          }
          return carrier.get(Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER));
        }
      };

  private final SumakObservability observability;

  TracingInterceptor(SumakObservability observability) {
    this.observability = observability;
  }

  @Override
  public <Q, R> ServerCall.Listener<Q> interceptCall(
      ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
    String fullMethod = call.getMethodDescriptor().getFullMethodName();
    int slash = fullMethod.indexOf('/');
    Context parent =
        observability
            .openTelemetry()
            .getPropagators()
            .getTextMapPropagator()
            .extract(Context.current(), headers, GETTER);
    Span span =
        observability
            .tracer()
            .spanBuilder(fullMethod)
            .setParent(parent)
            .setSpanKind(SpanKind.SERVER)
            .setAttribute("rpc.system", "grpc")
            .setAttribute("rpc.service", slash < 0 ? fullMethod : fullMethod.substring(0, slash))
            .setAttribute("rpc.method", slash < 0 ? "" : fullMethod.substring(slash + 1))
            .startSpan();
    LOG.atDebug().addKeyValue("operation", "identity.grpc.span").log("inbound span started");
    var ended = new AtomicBoolean();
    var tracing =
        new SimpleForwardingServerCall<Q, R>(call) {
          @Override
          public void close(Status status, Metadata trailers) {
            try {
              span.setAttribute("rpc.grpc.status_code", (long) status.getCode().value());
              if (!status.isOk()) {
                span.setStatus(StatusCode.ERROR);
              }
            } finally {
              end(span, ended);
              super.close(status, trailers);
            }
          }
        };
    try (var scope = span.makeCurrent();
        var mdc = observability.mdcScope(span)) {
      return new Scoped<>(next.startCall(tracing, headers), span, ended, observability);
    } catch (RuntimeException failure) {
      span.setStatus(StatusCode.ERROR);
      span.setAttribute("error.type", failure.getClass().getName());
      end(span, ended);
      throw failure;
    }
  }

  private static void end(Span span, AtomicBoolean ended) {
    if (ended.compareAndSet(false, true)) {
      span.end();
    }
  }

  private static final class Scoped<Q> extends SimpleForwardingServerCallListener<Q> {
    private final Span span;
    private final AtomicBoolean ended;
    private final SumakObservability observability;

    Scoped(
        ServerCall.Listener<Q> delegate,
        Span span,
        AtomicBoolean ended,
        SumakObservability observability) {
      super(delegate);
      this.span = span;
      this.ended = ended;
      this.observability = observability;
    }

    @Override
    public void onMessage(Q message) {
      try (var scope = span.makeCurrent();
          var mdc = observability.mdcScope(span)) {
        super.onMessage(message);
      }
    }

    @Override
    public void onHalfClose() {
      try (var scope = span.makeCurrent();
          var mdc = observability.mdcScope(span)) {
        super.onHalfClose();
      }
    }

    @Override
    public void onCancel() {
      try (var scope = span.makeCurrent();
          var mdc = observability.mdcScope(span)) {
        super.onCancel();
      } finally {
        span.setStatus(StatusCode.ERROR);
        end(span, ended);
      }
    }

    @Override
    public void onComplete() {
      try (var scope = span.makeCurrent();
          var mdc = observability.mdcScope(span)) {
        super.onComplete();
      } finally {
        end(span, ended);
      }
    }

    @Override
    public void onReady() {
      try (var scope = span.makeCurrent();
          var mdc = observability.mdcScope(span)) {
        super.onReady();
      }
    }
  }
}
