package ec.gob.sumak.support;

import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.observability.ServiceTelemetry;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.trace.SpanKind;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;

/**
 * Correlation and span scope of one inbound unary gRPC call (SCRUM-366). The reply is sent after
 * the server span ended, so a client that sees the response never races the exported span. Failures
 * are translated by the service's own mapper; only INTERNAL and UNAVAILABLE are logged as errors.
 */
public final class GrpcCalls {
  private final Logger log;
  private final String service;
  private final ServiceTelemetry telemetry;
  private final Function<RuntimeException, StatusRuntimeException> errorMapper;

  public GrpcCalls(
      Logger log,
      String service,
      ServiceTelemetry telemetry,
      Function<RuntimeException, StatusRuntimeException> errorMapper) {
    this.log = log;
    this.service = service;
    this.telemetry = telemetry;
    this.errorMapper = errorMapper;
  }

  public <T> void handle(String operation, StreamObserver<T> observer, Supplier<T> call) {
    try (var scope = CorrelationId.open(BearerTokenInterceptor.INBOUND_CORRELATION_ID.get())) {
      var span =
          telemetry.start(
              service + "/" + operation,
              SpanKind.SERVER,
              BearerTokenInterceptor.TRACE_HEADERS.get());
      span.setAttribute("rpc.system", "grpc");
      span.setAttribute("rpc.service", service);
      span.setAttribute("rpc.method", operation);
      long started = System.nanoTime();
      Runnable reply;
      try (var current = span.makeCurrent();
          var mdc = telemetry.mdc(span)) {
        log.atDebug().addKeyValue("operation", operation).log("gRPC call started");
        try {
          T response = call.get();
          span.setAttribute("rpc.grpc.status_code", 0L);
          log.atInfo()
              .addKeyValue("operation", operation)
              .addKeyValue("duration_ms", millisSince(started))
              .log("gRPC call completed");
          reply =
              () -> {
                observer.onNext(response);
                observer.onCompleted();
              };
        } catch (RuntimeException failure) {
          var status = errorMapper.apply(failure);
          var code = status.getStatus().getCode();
          span.setAttribute("rpc.grpc.status_code", (long) code.value());
          if (code == Status.Code.INTERNAL || code == Status.Code.UNAVAILABLE) {
            ServiceTelemetry.fail(span, failure);
            log.atError()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", code.name())
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call failed: {}", failure.getClass().getName());
          } else {
            log.atWarn()
                .addKeyValue("operation", operation)
                .addKeyValue("error_code", code.name())
                .addKeyValue("duration_ms", millisSince(started))
                .log("gRPC call rejected");
          }
          reply = () -> observer.onError(status);
        }
      } finally {
        span.end();
      }
      reply.run();
    }
  }

  private static long millisSince(long startedNanos) {
    return (System.nanoTime() - startedNanos) / 1_000_000;
  }
}
