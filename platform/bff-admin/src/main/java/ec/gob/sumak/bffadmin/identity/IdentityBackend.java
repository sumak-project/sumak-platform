package ec.gob.sumak.bffadmin.identity;

import com.google.common.util.concurrent.ListenableFuture;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.CitizenRegistrationServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc.IdentityServiceFutureStub;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUser;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RegisterCitizenRequest;
import ec.gob.sumak.contracts.auth.v1.RegisterCitizenResponse;
import ec.gob.sumak.contracts.auth.v1.RequestContext;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.function.BiFunction;
import reactor.core.publisher.Mono;

/**
 * Client of {@code sumak.auth.v1.IdentityService}. identity-svc authorizes every action. The
 * request context of each message is set here.
 */
public final class IdentityBackend implements AutoCloseable {
  private final GrpcClient client;

  IdentityBackend(String target, Duration queryDeadline, Duration commandDeadline) {
    this(target, queryDeadline, commandDeadline, OpenTelemetry.noop());
  }

  IdentityBackend(
      String target, Duration queryDeadline, Duration commandDeadline, OpenTelemetry telemetry) {
    this.client = new GrpcClient("identity", target, queryDeadline, commandDeadline, telemetry);
  }

  public Mono<Boolean> registerCitizen(CallContext caller, RegisterCitizenRequest.Builder request) {
    return client
        .command(
            "REGISTER_CITIZEN",
            caller,
            CitizenRegistrationServiceGrpc::newFutureStub,
            stub ->
                stub.registerCitizen(
                    request
                        .setContext(
                            RegisterCitizenRequest.Context.newBuilder()
                                .setRequestId(caller.requestId()))
                        .build()))
        .map(RegisterCitizenResponse::getRegistered);
  }

  public Mono<MyAdminIdentityResponse> myAdminIdentity(CallContext caller) {
    return query(
        "MY_ADMIN_IDENTITY",
        caller,
        (stub, context) ->
            stub.myAdminIdentity(MyAdminIdentityRequest.newBuilder().setContext(context).build()));
  }

  public Mono<InstitutionalUsersResponse> institutionalUsers(
      CallContext caller, InstitutionalUsersRequest.Builder request) {
    return query(
        "INSTITUTIONAL_USERS",
        caller,
        (stub, context) -> stub.institutionalUsers(request.setContext(context).build()));
  }

  public Mono<InstitutionalUser> linkInstitutionalUser(
      CallContext caller, LinkInstitutionalUserRequest.Builder request) {
    return command(
        "LINK_INSTITUTIONAL_USER",
        caller,
        (stub, context) -> stub.linkInstitutionalUser(request.setContext(context).build()));
  }

  public Mono<InstitutionalUser> assignInstitutionalRoles(
      CallContext caller, AssignInstitutionalRolesRequest.Builder request) {
    return command(
        "ASSIGN_INSTITUTIONAL_ROLES",
        caller,
        (stub, context) -> stub.assignInstitutionalRoles(request.setContext(context).build()));
  }

  public Mono<InstitutionalUser> setInstitutionalUserStatus(
      CallContext caller, SetInstitutionalUserStatusRequest.Builder request) {
    return command(
        "SET_INSTITUTIONAL_USER_STATUS",
        caller,
        (stub, context) -> stub.setInstitutionalUserStatus(request.setContext(context).build()));
  }

  private <T> Mono<T> query(
      String operation,
      CallContext caller,
      BiFunction<IdentityServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    return client.query(
        operation,
        caller,
        IdentityServiceGrpc::newFutureStub,
        stub -> invocation.apply(stub, context(caller)));
  }

  private <T> Mono<T> command(
      String operation,
      CallContext caller,
      BiFunction<IdentityServiceFutureStub, RequestContext, ListenableFuture<T>> invocation) {
    return client.command(
        operation,
        caller,
        IdentityServiceGrpc::newFutureStub,
        stub -> invocation.apply(stub, context(caller)));
  }

  private static RequestContext context(CallContext caller) {
    return RequestContext.newBuilder().setRequestId(caller.requestId()).build();
  }

  @Override
  public void close() {
    client.close();
  }
}
