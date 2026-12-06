package ec.gob.sumak.bffadmin.backend;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.logging.CorrelationId;
import io.grpc.Channel;
import io.grpc.Deadline;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.MetadataUtils;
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
  private static final Logger LOG = LoggerFactory.getLogger(GrpcClient.class);

  private final String service;
  private final Duration queryDeadline;
  private final Duration commandDeadline;
  private final ManagedChannel channel;

  /** {@code service} only names the backend in the log. */
  public GrpcClient(
      String service, String target, Duration queryDeadline, Duration commandDeadline) {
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
          headers.put(AUTHORIZATION, "Bearer " + caller.requireAccessToken());
          headers.put(CORRELATION_ID, caller.correlationId());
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
          sink.onCancel(() -> future.cancel(true));
          Futures.addCallback(
              future,
              new FutureCallback<T>() {
                @Override
                public void onSuccess(T response) {
                  log(operation, null, caller, start);
                  sink.success(response);
                }

                @Override
                public void onFailure(Throwable failure) {
                  var code = code(Status.fromThrowable(failure).getCode());
                  log(operation, code, caller, start);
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
  private void log(String operation, ApiError.Code outcome, CallContext caller, long start) {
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
    event.log("{} call {}", service, outcome == null ? "completed" : "failed");
  }

  @Override
  public void close() {
    LOG.atInfo()
        .addKeyValue("operation", "close_channel")
        .log("{} backend channel closed", service);
    channel.shutdownNow();
  }
}
