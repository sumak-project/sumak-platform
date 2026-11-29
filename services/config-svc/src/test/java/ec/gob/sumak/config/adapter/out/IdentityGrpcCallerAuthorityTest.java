package ec.gob.sumak.config.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.config.application.port.CallerRejectedException;
import ec.gob.sumak.config.application.port.InstitutionalRole;
import ec.gob.sumak.config.application.port.RoleGrant;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityResponse;
import ec.gob.sumak.contracts.auth.v1.RoleAssignment;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Runs the Identity client against an in-process stand-in of the Identity contract. */
class IdentityGrpcCallerAuthorityTest {
  private static final java.util.UUID ACCOUNT = new java.util.UUID(0, 9);

  private final AtomicReference<String> authorization = new AtomicReference<>();
  private volatile Status failure;
  private volatile boolean silent;
  private volatile MyAdminIdentityResponse response =
      MyAdminIdentityResponse.newBuilder().setAccountRef(ACCOUNT.toString()).build();
  private Server server;
  private ManagedChannel channel;
  private IdentityGrpcCallerAuthority authority;

  @BeforeEach
  void start() throws IOException {
    var name = InProcessServerBuilder.generateName();
    var identity =
        new IdentityServiceGrpc.IdentityServiceImplBase() {
          @Override
          public void myAdminIdentity(
              MyAdminIdentityRequest request, StreamObserver<MyAdminIdentityResponse> observer) {
            if (silent) {
              return;
            }
            if (failure != null) {
              observer.onError(failure.asRuntimeException());
              return;
            }
            observer.onNext(response);
            observer.onCompleted();
          }
        };
    var capture =
        new ServerInterceptor() {
          @Override
          public <Q, R> ServerCall.Listener<Q> interceptCall(
              ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
            authorization.set(
                headers.get(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)));
            return next.startCall(call, headers);
          }
        };
    server =
        InProcessServerBuilder.forName(name)
            .addService(ServerInterceptors.intercept(identity, capture))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).build();
    authority = new IdentityGrpcCallerAuthority(channel, Duration.ofSeconds(5));
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
  }

  @Test
  void forwardsTheTokenAndKeepsOnlyScopedInstitutionalRoles() {
    response =
        MyAdminIdentityResponse.newBuilder()
            .setAccountRef(ACCOUNT.toString())
            .addRoles(role("INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR", "GLOBAL"))
            .addRoles(role("INSTITUTIONAL_ROLE_CITIZEN", "GLOBAL"))
            .addRoles(role("INSTITUTIONAL_ROLE_UNSPECIFIED", "GLOBAL"))
            .addRoles(role("INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR", ""))
            .build();

    List<RoleGrant> roles = authority.authenticate("synthetic-token").roles();

    assertThat(roles)
        .containsExactly(new RoleGrant(InstitutionalRole.SUPER_ADMINISTRATOR, "GLOBAL"));
    assertThat(authorization.get()).isEqualTo("Bearer synthetic-token");
  }

  @Test
  void anAnswerWithoutAUsableAccountFailsClosed() {
    response = MyAdminIdentityResponse.newBuilder().setAccountRef("not-an-account").build();

    assertThatThrownBy(() -> authority.authenticate("synthetic-token"))
        .isInstanceOf(CallerAuthorityUnavailableException.class);
  }

  @Test
  void aRejectedTokenStaysUnauthenticated() {
    assertRejected(Status.UNAUTHENTICATED, CallerRejectedException.Reason.UNAUTHENTICATED);
  }

  @Test
  void aDeniedAccountStaysDenied() {
    assertRejected(Status.PERMISSION_DENIED, CallerRejectedException.Reason.PERMISSION_DENIED);
  }

  @ParameterizedTest
  @EnumSource(
      value = Status.Code.class,
      names = {"UNAVAILABLE", "INTERNAL", "UNKNOWN", "UNIMPLEMENTED", "NOT_FOUND"})
  void anyOtherFailureFailsClosed(Status.Code code) {
    failure = code.toStatus();

    assertThatThrownBy(() -> authority.authenticate("synthetic-token"))
        .isInstanceOf(CallerAuthorityUnavailableException.class)
        .hasNoCause();
  }

  @Test
  void anUnansweredCallEndsAtTheTimeout() {
    silent = true;
    var impatient = new IdentityGrpcCallerAuthority(channel, Duration.ofMillis(100));

    assertThatThrownBy(() -> impatient.authenticate("synthetic-token"))
        .isInstanceOf(CallerAuthorityUnavailableException.class);
  }

  private void assertRejected(Status status, CallerRejectedException.Reason reason) {
    failure = status;

    assertThatThrownBy(() -> authority.authenticate("synthetic-token"))
        .isInstanceOfSatisfying(
            CallerRejectedException.class,
            rejected -> assertThat(rejected.reason()).isEqualTo(reason));
  }

  private static RoleAssignment role(String role, String scope) {
    return RoleAssignment.newBuilder()
        .setRole(ec.gob.sumak.contracts.auth.v1.InstitutionalRole.valueOf(role))
        .setScope(scope)
        .build();
  }
}
