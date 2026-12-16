package ec.gob.sumak.bffadmin.backend;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.telemetry.Tracing;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.observability.TraceMdc;
import io.grpc.Channel;
import io.grpc.Deadline;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.MetadataUtils;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import reactor.core.publisher.Mono;

/**
 * Non-blocking gRPC channel to one backend service. Plaintext, without retries, balancing calls
 * round robin over the addresses of the target (a {@code dns:///} name of a headless service yields
 * one per instance). It forwards the caller token; the backend authorizes every action.
 */
public final class GrpcClient implements AutoCloseable {
  private static final Duration MAX_DEADLINE = Duration.ofSeconds(5);
  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  private static final Metadata.Key<String> CORRELATION_ID =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);
  private static final AttributeKey<String> RPC_SYSTEM = AttributeKey.stringKey("rpc.system");
  private static final AttributeKey<String> RPC_SERVICE = AttributeKey.stringKey("rpc.service");
  private static final AttributeKey<String> RPC_METHOD = AttributeKey.stringKey("rpc.method");
  private static final AttributeKey<String> ERROR_CODE = AttributeKey.stringKey("error_code");
  private static final Logger LOG = LoggerFactory.getLogger(GrpcClient.class);

  private final String service;
  private final Duration queryDeadline;
  private final Duration commandDeadline;
  private final ManagedChannel channel;
  private final OpenTelemetry telemetry;
  private final Tracer tracer;
  private final String serviceToken;

  /** {@code service} only names the backend in the log. */
  public GrpcClient(
      String service, String target, Duration queryDeadline, Duration commandDeadline) {
    this(service, target, queryDeadline, commandDeadline, OpenTelemetry.noop());
  }

  /** Every call is a {@code CLIENT} span and carries {@code traceparent} to the backend. */
  public GrpcClient(
      String service,
      String target,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry) {
    this(service, target, queryDeadline, commandDeadline, telemetry, null);
  }

  /**
   * With a {@code serviceToken} every call authenticates as this service instead of forwarding the
   * caller token; the caller must still be authenticated. The token is never logged.
   */
  public GrpcClient(
      String service,
      String target,
      Duration queryDeadline,
      Duration commandDeadline,
      OpenTelemetry telemetry,
      String serviceToken) {
    this.serviceToken = serviceToken;
    this.telemetry = telemetry;
    this.tracer = telemetry.getTracer("ec.gob.sumak.bff-admin");
    this.service = service;
    this.queryDeadline = bounded(queryDeadline);
    this.commandDeadline = bounded(commandDeadline);
    this.channel =
        ManagedChannelBuilder.forTarget(target)
            .defaultLoadBalancingPolicy("round_robin")
            .usePlaintext()
            .disableRetry()
            .build();
    LOG.atInfo()
        .addKeyValue("operation", "open_channel")
        .log("{} backend channel created", service);
  }

  private static Duration bounded(Duration deadline) {
    if (deadline.isNegative() || deadline.isZero() || deadline.compareTo(MAX_DEADLINE) > 0) {
      throw new IllegalArgumentException("deadline must be positive and at most 5 seconds");
    }
    return deadline;
  }

  /** Deadline of a whole HTTP request, started when the request is received. */
  public static Deadline requestDeadline() {
    return Deadline.after(MAX_DEADLINE.toNanos(), TimeUnit.NANOSECONDS);
  }

  /** A read, bounded by the query deadline. */
  public <S extends AbstractStub<S>, T> Mono<T> query(
      String operation,
      CallContext caller,
      Function<Channel, S> stubs,
      Function<S, ListenableFuture<T>> invocation) {
    return call(operation, caller, queryDeadline, stubs, invocation);
  }

  /** A write, bounded by the command deadline. */
  public <S extends AbstractStub<S>, T> Mono<T> command(
      String operation,
      CallContext caller,
      Function<Channel, S> stubs,
      Function<S, ListenableFuture<T>> invocation) {
    return call(operation, caller, commandDeadline, stubs, invocation);
  }

  private <S extends AbstractStub<S>, T> Mono<T> call(
      String operation,
      CallContext caller,
      Duration timeout,
      Function<Channel, S> stubs,
      Function<S, ListenableFuture<T>> invocation) {
    return Mono.create(
        sink -> {
          var headers = new Metadata();
          if (!("identity".equals(service) && "REGISTER_CITIZEN".equals(operation))) {
            String callerToken = caller.requireAccessToken();
            headers.put(
                AUTHORIZATION, "Bearer " + (serviceToken != null ? serviceToken : callerToken));
          }
          headers.put(CORRELATION_ID, caller.correlationId());
          // Only fixed, non sensitive names and the backend outcome code reach the span.
          Span span;
          try (var correlation = CorrelationId.open(caller.correlationId())) {
            span =
                tracer
                    .spanBuilder("grpc " + service + "/" + operation)
                    .setParent(caller.trace())
                    .setSpanKind(SpanKind.CLIENT)
                    .setAttribute(RPC_SYSTEM, "grpc")
                    .setAttribute(RPC_SERVICE, service)
                    .setAttribute(RPC_METHOD, operation)
                    .startSpan();
          }
          Tracing.inject(telemetry, caller.trace().with(span), headers);
          LOG.atDebug()
              .addKeyValue("operation", operation)
              .addKeyValue("correlation_id", caller.correlationId())
              .log("{} call started", service);
          var stub =
              stubs
                  .apply(channel)
                  .withDeadline(
                      Deadline.after(timeout.toNanos(), TimeUnit.NANOSECONDS)
                          .minimum(caller.deadline()))
                  .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
          long start = System.nanoTime();
          var future = invocation.apply(stub);
          sink.onCancel(
              () -> {
                future.cancel(true);
                span.end();
              });
          Futures.addCallback(
              future,
              new FutureCallback<T>() {
                @Override
                public void onSuccess(T response) {
                  log(operation, null, caller, start, span);
                  span.end();
                  sink.success(response);
                }

                @Override
                public void onFailure(Throwable failure) {
                  var code = code(Status.fromThrowable(failure).getCode());
                  log(operation, code, caller, start, span);
                  span.setAttribute(ERROR_CODE, code.name());
                  span.setStatus(StatusCode.ERROR);
                  span.end();
                  sink.error(new ApiError(code));
                }
              },
              MoreExecutors.directExecutor());
        });
  }

  private static ApiError.Code code(Status.Code status) {
    return switch (status) {
      case UNAUTHENTICATED -> ApiError.Code.UNAUTHENTICATED;
      case PERMISSION_DENIED -> ApiError.Code.FORBIDDEN;
      case NOT_FOUND -> ApiError.Code.NOT_FOUND;
      case INVALID_ARGUMENT -> ApiError.Code.VALIDATION_FAILED;
      case ABORTED, ALREADY_EXISTS -> ApiError.Code.CONFLICT;
      case FAILED_PRECONDITION -> ApiError.Code.PRECONDITION_FAILED;
      case RESOURCE_EXHAUSTED -> ApiError.Code.RATE_LIMITED;
      case UNAVAILABLE -> ApiError.Code.UNAVAILABLE;
      case DEADLINE_EXCEEDED -> ApiError.Code.DEADLINE_EXCEEDED;
      case OK, CANCELLED, UNKNOWN, OUT_OF_RANGE, UNIMPLEMENTED, INTERNAL, DATA_LOSS ->
          ApiError.Code.INTERNAL;
    };
  }

  /** OK is detail; handled rejections are warnings; failures of the backend are errors. */
  private void log(
      String operation, ApiError.Code outcome, CallContext caller, long start, Span span) {
    var level =
        outcome == null
            ? Level.DEBUG
            : switch (outcome) {
              case UNAVAILABLE, DEADLINE_EXCEEDED, INTERNAL -> Level.ERROR;
              default -> Level.WARN;
            };
    var event =
        LOG.atLevel(level)
            .addKeyValue("operation", operation)
            .addKeyValue("correlation_id", caller.correlationId())
            .addKeyValue("duration_ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    if (outcome != null) {
      event = event.addKeyValue("error_code", outcome.name());
    }
    // trace_id and span_id of the client span reach the JSON log through the MDC.
    try (var scope = TraceMdc.open(span)) {
      event.log("{} call {}", service, outcome == null ? "completed" : "failed");
    }
  }

  @Override
  public void close() {
    LOG.atInfo()
        .addKeyValue("operation", "close_channel")
        .log("{} backend channel closed", service);
    channel.shutdownNow();
  }
}
