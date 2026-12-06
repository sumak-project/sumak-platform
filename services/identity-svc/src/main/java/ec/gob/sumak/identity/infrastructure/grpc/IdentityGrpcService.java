package ec.gob.sumak.identity.infrastructure.grpc;

import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUser;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import ec.gob.sumak.identity.application.AssignInstitutionalRolesService;
import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.ListInstitutionalUsersService;
import ec.gob.sumak.identity.application.MyAdminIdentityService;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusService;
import ec.gob.sumak.identity.infrastructure.telemetry.GrpcFailureLog;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.auth.v1.IdentityService}. The actor always comes from the access
 * token; each use case authorizes the action again.
 */
public final class IdentityGrpcService extends IdentityServiceGrpc.IdentityServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(IdentityGrpcService.class);

  private final AuthenticateCallerService authentication;
  private final MyAdminIdentityService myAdminIdentity;
  private final ListInstitutionalUsersService listUsers;
  private final LinkInstitutionalUserService linkUser;
  private final AssignInstitutionalRolesService assignRoles;
  private final SetInstitutionalUserStatusService setStatus;

  public IdentityGrpcService(
      AuthenticateCallerService authentication,
      MyAdminIdentityService myAdminIdentity,
      ListInstitutionalUsersService listUsers,
      LinkInstitutionalUserService linkUser,
      AssignInstitutionalRolesService assignRoles,
      SetInstitutionalUserStatusService setStatus) {
    this.authentication = authentication;
    this.myAdminIdentity = myAdminIdentity;
    this.listUsers = listUsers;
    this.linkUser = linkUser;
    this.assignRoles = assignRoles;
    this.setStatus = setStatus;
  }

  @Override
  public void myAdminIdentity(
      MyAdminIdentityRequest request, StreamObserver<MyAdminIdentityResponse> observer) {
    handle(observer, actor -> IdentityMessageMapper.response(myAdminIdentity.get(actor)));
  }

  @Override
  public void institutionalUsers(
      InstitutionalUsersRequest request, StreamObserver<InstitutionalUsersResponse> observer) {
    handle(
        observer,
        actor ->
            IdentityMessageMapper.response(
                listUsers.list(IdentityMessageMapper.query(actor, request))));
  }

  @Override
  public void linkInstitutionalUser(
      LinkInstitutionalUserRequest request, StreamObserver<InstitutionalUser> observer) {
    handle(
        observer,
        actor -> {
          var user = linkUser.link(IdentityMessageMapper.command(actor, request));
          return IdentityMessageMapper.user(
              user.accountRef(), user.status(), user.roles(), user.version());
        });
  }

  @Override
  public void assignInstitutionalRoles(
      AssignInstitutionalRolesRequest request, StreamObserver<InstitutionalUser> observer) {
    handle(
        observer,
        actor -> {
          var user = assignRoles.assign(IdentityMessageMapper.command(actor, request));
          return IdentityMessageMapper.user(
              user.accountRef(), user.status(), user.roles(), user.version());
        });
  }

  @Override
  public void setInstitutionalUserStatus(
      SetInstitutionalUserStatusRequest request, StreamObserver<InstitutionalUser> observer) {
    handle(
        observer,
        actor -> {
          var user = setStatus.setStatus(IdentityMessageMapper.command(actor, request));
          return IdentityMessageMapper.user(
              user.accountRef(), user.status(), user.roles(), user.version());
        });
  }

  private <T> void handle(StreamObserver<T> observer, Function<UUID, T> call) {
    T response;
    LOG.atDebug().addKeyValue("operation", "identity.grpc.call").log("identity gRPC call received");
    try {
      requireLiveCall();
      var caller = authentication.authenticate(BearerTokenInterceptor.ACCESS_TOKEN.get());
      // Authentication can consume the budget; a command must not start after it ran out.
      requireLiveCall();
      response = call.apply(caller.accountId());
    } catch (StatusRuntimeException ended) {
      // Deadline or cancellation: handled, not a failure of the service.
      LOG.atWarn()
          .addKeyValue("operation", "identity.grpc.call")
          .addKeyValue("error_code", ended.getStatus().getCode().name())
          .log("identity gRPC call ended before completion");
      fail(observer, ended);
      return;
    } catch (RuntimeException failure) {
      var status = GrpcErrorMapper.toStatus(failure);
      if (status.getStatus().getCode() == Status.Code.INTERNAL) {
        GrpcFailureLog.internal();
      }
      fail(observer, status);
      return;
    }
    LOG.atDebug().addKeyValue("operation", "identity.grpc.call").log("identity gRPC call answered");
    if (!isCancelled(observer)) {
      observer.onNext(response);
      observer.onCompleted();
    }
  }

  private static void requireLiveCall() {
    var context = Context.current();
    if (context.isCancelled()) {
      var deadline = context.getDeadline();
      throw (deadline != null && deadline.isExpired() ? Status.DEADLINE_EXCEEDED : Status.CANCELLED)
          .asRuntimeException();
    }
  }

  private static void fail(StreamObserver<?> observer, StatusRuntimeException status) {
    if (!isCancelled(observer)) {
      observer.onError(status);
    }
  }

  private static boolean isCancelled(StreamObserver<?> observer) {
    return observer instanceof ServerCallStreamObserver<?> server && server.isCancelled();
  }
}
