package ec.gob.sumak.bffadmin.identity;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc.IdentityServiceFutureStub;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUser;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RequestContext;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import io.grpc.Deadline;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.stub.MetadataUtils;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

/**
 * Non-blocking client of {@code sumak.auth.v1.IdentityService}. Plaintext, without retries. It
 * forwards the caller token; identity-svc authorizes every action. The request context of each
 * message is set here.
 */
public final class IdentityBackend implements AutoCloseable {
  static final Duration MAX_DEADLINE = Duration.ofSeconds(5);
  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  private static final Logger LOG = LoggerFactory.getLogger(IdentityBackend.class);

  private final ManagedChannel channel;
  private final Duration queryDeadline;
  private final Duration commandDeadline;

  IdentityBackend(String target, Duration queryDeadline, Duration commandDeadline) {
    this.queryDeadline = bounded(queryDeadline);
    this.commandDeadline = bounded(commandDeadline);
    this.channel = ManagedChannelBuilder.forTarget(target).usePlaintext().disableRetry().build();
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

  public Mono<MyAdminIdentityResponse> myAdminIdentity(CallContext caller) {
    return call(
        "MY_ADMIN_IDENTITY",
        caller,
        queryDeadline,
        (stub, context) ->
            stub.myAdminIdentity(MyAdminIdentityRequest.newBuilder().setContext(context).build()));
  }

  public Mono<InstitutionalUsersResponse> institutionalUsers(
      CallContext caller, InstitutionalUsersRequest.Builder request) {
    return call(
        "INSTITUTIONAL_USERS",
        caller,
        queryDeadline,
        (stub, context) -> stub.institutionalUsers(request.setContext(context).build()));
  }

  public Mono<InstitutionalUser> linkInstitutionalUser(
      CallContext caller, LinkInstitutionalUserRequest.Builder request) {
    return call(
        "LINK_INSTITUTIONAL_USER",
        caller,
        commandDeadline,
        (stub, context) -> stub.linkInstitutionalUser(request.setContext(context).build()));
  }

  public Mono<InstitutionalUser> assignInstitutionalRoles(
      CallContext caller, AssignInstitutionalRolesRequest.Builder request) {
    return call(
        "ASSIGN_INSTITUTIONAL_ROLES",
        caller,
        commandDeadline,
        (stub, context) -> stub.assignInstitutionalRoles(request.setContext(context).build()));
  }

  public Mono<InstitutionalUser> setInstitutionalUserStatus(
      CallContext caller, SetInstitutionalUserStatusRequest.Builder request) {
    return call(
        "SET_INSTITUTIONAL_USER_STATUS",
        caller,
        commandDeadline,
        (stub, context) -> stub.setInstitutionalUserStatus(request.setContext(context).build()));
  }

  private <T> Mono<T> call(
      String operation,
      CallContext caller,
      Duration timeout,
      BiFunction<IdentityServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    return Mono.create(
        sink -> {
          var headers = new Metadata();
          headers.put(AUTHORIZATION, "Bearer " + caller.requireAccessToken());
          var stub =
              IdentityServiceGrpc.newFutureStub(channel)
                  .withDeadline(
                      Deadline.after(timeout.toNanos(), TimeUnit.NANOSECONDS)
                          .minimum(caller.deadline()))
                  .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
          var context = RequestContext.newBuilder().setRequestId(caller.requestId()).build();
          long start = System.nanoTime();
          var future = invocation.apply(stub, context);
          sink.onCancel(() -> future.cancel(true));
          Futures.addCallback(
              future,
              new FutureCallback<T>() {
                @Override
                public void onSuccess(T response) {
                  log(operation, "OK", caller, start);
                  sink.success(response);
                }

                @Override
                public void onFailure(Throwable failure) {
                  var code = code(Status.fromThrowable(failure).getCode());
                  log(operation, code.name(), caller, start);
                  sink.error(new ApiError(code));
                }
              },
              MoreExecutors.directExecutor());
        });
  }

  static ApiError.Code code(Status.Code status) {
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

  private static void log(String operation, String outcome, CallContext caller, long start) {
    LOG.atInfo()
        .addKeyValue("operation", operation)
        .addKeyValue("outcome", outcome)
        .addKeyValue("request_id", caller.requestId())
        .addKeyValue("duration_ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
        .log("identity call completed");
  }

  @Override
  public void close() {
    channel.shutdownNow();
  }
}
