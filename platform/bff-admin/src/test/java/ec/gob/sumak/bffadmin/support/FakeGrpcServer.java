package ec.gob.sumak.bffadmin.support;

import com.google.protobuf.Message;
import io.grpc.BindableService;
import io.grpc.Context;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/** Loopback stand-in for a backend. It records every call and answers what a test sets. */
public abstract class FakeGrpcServer implements AutoCloseable {
  /** One received call; {@code remainingMillis} is the deadline left when it arrived. */
  public record Call(
      Message request, String authorization, Long remainingMillis, String correlationId) {}

  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

  private static final Metadata.Key<String> CORRELATION_ID =
      Metadata.Key.of("x-correlation-id", Metadata.ASCII_STRING_MARSHALLER);

  private static final Metadata.Key<String> TRACEPARENT =
      Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER);

  private final List<Call> calls = new CopyOnWriteArrayList<>();
  private Server server;
  private volatile String authorization;
  private volatile String correlationId;
  private volatile String traceparent;
  private volatile Status failure;
  private volatile boolean silent;
  private volatile Message response;

  /** Called once by the subclass constructor. */
  protected final void start(BindableService service) {
    var capture =
        new ServerInterceptor() {
          @Override
          public <Q, R> ServerCall.Listener<Q> interceptCall(
              ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
            authorization = headers.get(AUTHORIZATION);
            correlationId = headers.get(CORRELATION_ID);
            traceparent = headers.get(TRACEPARENT);
            return next.startCall(call, headers);
          }
        };
    try {
      server =
          NettyServerBuilder.forAddress(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
              .addService(ServerInterceptors.intercept(service, capture))
              .build()
              .start();
    } catch (IOException startFailure) {
      throw new IllegalStateException(startFailure);
    }
  }

  public String target() {
    return "localhost:" + server.getPort();
  }

  public InetSocketAddress address() {
    return new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getPort());
  }

  public List<Call> calls() {
    return calls;
  }

  /** W3C {@code traceparent} of the last call, or null. */
  public String lastTraceparent() {
    return traceparent;
  }

  public void reset() {
    traceparent = null;
    calls.clear();
    failure = null;
    response = null;
    silent = false;
  }

  public void respond(Message message) {
    response = message;
  }

  /** The description carries a marker that must never reach a client. */
  public void fail(Status status) {
    failure = status.withDescription("secret-backend-detail");
  }

  public void neverAnswer() {
    silent = true;
  }

  @Override
  public void close() {
    server.shutdownNow();
  }

  @SuppressWarnings("unchecked")
  protected final <T extends Message> void answer(Message request, StreamObserver<T> observer) {
    var deadline = Context.current().getDeadline();
    calls.add(
        new Call(
            request,
            authorization,
            deadline == null ? null : deadline.timeRemaining(TimeUnit.MILLISECONDS),
            correlationId));
    if (silent) {
      return;
    }
    if (failure != null) {
      observer.onError(failure.asRuntimeException());
      return;
    }
    observer.onNext((T) response);
    observer.onCompleted();
  }
}
