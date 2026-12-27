package ec.gob.sumak.budget.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.budget.application.port.CallerRejectedException;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.InstitutionalRole;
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
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Consumer side of the Identity authorization contract. */
class IdentityGrpcCallerAuthorityTest {
  private final AtomicReference<String> authorization = new AtomicReference<>();
  private MyAdminIdentityResponse answer;
  private Status failure;
  private Server server;
  private ManagedChannel channel;

  @BeforeEach
  void start() throws Exception {
    var identity =
        new IdentityServiceGrpc.IdentityServiceImplBase() {
          @Override
          public void myAdminIdentity(
              MyAdminIdentityRequest request, StreamObserver<MyAdminIdentityResponse> observer) {
            if (failure != null) {
              observer.onError(failure.asRuntimeException());
              return;
            }
            observer.onNext(answer);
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
    var name = "identity-" + UUID.randomUUID();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(ServerInterceptors.intercept(identity, capture))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
  }

  private IdentityGrpcCallerAuthority authority() {
    return new IdentityGrpcCallerAuthority(channel, Duration.ofSeconds(2));
  }

  private static RoleAssignment role(InstitutionalRole role, String scope) {
    return RoleAssignment.newBuilder().setRole(role).setScope(scope).build();
  }

  @Test
  void forwardsTheCallersTokenAndKeepsOnlyScopedKnownRoles() {
    var account = UUID.randomUUID();
    answer =
        MyAdminIdentityResponse.newBuilder()
            .setAccountRef(account.toString())
            .addRoles(
                role(
                    InstitutionalRole.INSTITUTIONAL_ROLE_WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL"))
            .addRoles(role(InstitutionalRole.INSTITUTIONAL_ROLE_SUPER_ADMINISTRATOR, ""))
            .addRoles(role(InstitutionalRole.INSTITUTIONAL_ROLE_UNSPECIFIED, "GLOBAL"))
            .build();

    var caller = authority().authenticate("synthetic-token");

    assertThat(authorization.get()).isEqualTo("Bearer synthetic-token");
    assertThat(caller.accountRef()).isEqualTo(account);
    assertThat(caller.roles())
        .extracting(grant -> grant.role().name())
        .containsExactly("WORKS_AND_FINANCE_ADMINISTRATOR");
  }

  @ParameterizedTest
  @ValueSource(strings = {"UNAUTHENTICATED", "PERMISSION_DENIED"})
  void identityRefusalsStayRefusals(String code) {
    failure = Status.fromCode(Status.Code.valueOf(code));

    assertThatThrownBy(() -> authority().authenticate("t"))
        .isInstanceOfSatisfying(
            CallerRejectedException.class,
            rejected -> assertThat(rejected.reason().name()).isEqualTo(code));
  }

  @Test
  void anyOtherFailureOrAnUnusableAccountIsUnavailable() {
    failure = Status.UNAVAILABLE;
    assertThatThrownBy(() -> authority().authenticate("t"))
        .isInstanceOf(CallerAuthorityUnavailableException.class);

    failure = null;
    answer = MyAdminIdentityResponse.getDefaultInstance();
    assertThatThrownBy(() -> authority().authenticate("t"))
        .isInstanceOf(CallerAuthorityUnavailableException.class);
  }

  @Test
  void theTimeoutMustBePositive() {
    assertThatThrownBy(() -> new IdentityGrpcCallerAuthority(channel, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
