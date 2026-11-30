package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.auth.v1.AssignInstitutionalRolesRequest;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUser;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersResponse;
import ec.gob.sumak.contracts.auth.v1.LinkInstitutionalUserRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.SetInstitutionalUserStatusRequest;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for identity-svc. */
public final class FakeIdentityServer extends FakeGrpcServer {
  public FakeIdentityServer() {
    start(new Service());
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
  }
}
