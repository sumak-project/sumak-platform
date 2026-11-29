package ec.gob.sumak.bffadmin.support;

import com.google.protobuf.Message;
import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUser;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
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

/** Loopback stand-in for identity-svc. It records every call and answers what a test sets. */
public final class FakeIdentityServer implements AutoCloseable {
  /** One received call; {@code remainingMillis} is the deadline left when it arrived. */
  public record Call(Message request, String authorization, Long remainingMillis) {}

  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

  private final List<Call> calls = new CopyOnWriteArrayList<>();
  private final Server server;
  private volatile String authorization;
  private volatile Status failure;
  private volatile boolean silent;
  private volatile Message response;

  public FakeIdentityServer() {
    var capture =
        new ServerInterceptor() {
          @Override
          public <Q, R> ServerCall.Listener<Q> interceptCall(
              ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
            authorization = headers.get(AUTHORIZATION);
            return next.startCall(call, headers);
          }
        };
    try {
      server =
          NettyServerBuilder.forAddress(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
              .addService(ServerInterceptors.intercept(new Service(), capture))
              .build()
              .start();
    } catch (IOException startFailure) {
      throw new IllegalStateException(startFailure);
    }
  }

  public String target() {
    return "localhost:" + server.getPort();
  }

  public List<Call> calls() {
    return calls;
  }

  public void reset() {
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

  private final class Service extends IdentityServiceGrpc.IdentityServiceImplBase {
    @Override
    public void myAdminIdentity(
        MyAdminIdentityRequest request, StreamObserver<MyAdminIdentityResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void institutionalUsers(
        InstitutionalUsersRequest request, StreamObserver<InstitutionalUsersResponse> observer) {
      answer(request, observer);
    }

    @Override
    public void linkInstitutionalUser(
        LinkInstitutionalUserRequest request, StreamObserver<InstitutionalUser> observer) {
      answer(request, observer);
    }

    @Override
    public void assignInstitutionalRoles(
        AssignInstitutionalRolesRequest request, StreamObserver<InstitutionalUser> observer) {
      answer(request, observer);
    }

    @Override
    public void setInstitutionalUserStatus(
        SetInstitutionalUserStatusRequest request, StreamObserver<InstitutionalUser> observer) {
      answer(request, observer);
    }

    @SuppressWarnings("unchecked")
    private <T extends Message> void answer(Message request, StreamObserver<T> observer) {
      var deadline = Context.current().getDeadline();
      calls.add(
          new Call(
              request,
              authorization,
              deadline == null ? null : deadline.timeRemaining(TimeUnit.MILLISECONDS)));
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
}
