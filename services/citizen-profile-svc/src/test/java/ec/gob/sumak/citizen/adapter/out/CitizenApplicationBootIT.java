package ec.gob.sumak.citizen.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.citizen.CitizenProfileServiceApplication;
import ec.gob.sumak.citizen.adapter.in.CitizenGrpcServer;
import ec.gob.sumak.citizen.application.ApplyIdentityLinkedService;
import ec.gob.sumak.citizen.application.ApplyOutcome;
import ec.gob.sumak.citizen.application.IdentityLinkedEvent;
import ec.gob.sumak.contracts.citizen.v1.CitizenProfileServiceGrpc;
import ec.gob.sumak.contracts.citizen.v1.MyProfileRequest;
import io.grpc.CallCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;

/** Boots the real service against PostgreSQL: wiring, runtime role and the gRPC listener. */
class CitizenApplicationBootIT {
  private static PostgreSQLContainer<?> postgres;
  private static ConfigurableApplicationContext context;
  private static ManagedChannel channel;

  @BeforeAll
  static void start() throws Exception {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    CitizenDatabase.bootstrapRoles(postgres);
    CitizenDatabase.migrate(postgres);
    context =
        SpringApplication.run(
            CitizenProfileServiceApplication.class,
            "--server.port=0",
            "--sumak.citizen.grpc.port=0",
            "--sumak.citizen.grpc.service-token=synthetic-boot-token",
            "--CITIZEN_DB_URL=" + CitizenDatabase.url(postgres, CitizenDatabase.DATABASE),
            "--CITIZEN_DB_USERNAME=" + CitizenDatabase.RUNTIME_USER,
            "--CITIZEN_DB_PASSWORD=" + CitizenDatabase.RUNTIME_PASSWORD);
    channel =
        NettyChannelBuilder.forAddress("127.0.0.1", context.getBean(CitizenGrpcServer.class).port())
            .usePlaintext()
            .build();
  }

  @AfterAll
  static void stop() {
    channel.shutdownNow();
    context.close();
    postgres.stop();
  }

  private static CallCredentials bearer(String token) {
    return new CallCredentials() {
      @Override
      public void applyRequestMetadata(
          RequestInfo requestInfo, Executor appExecutor, MetadataApplier applier) {
        var headers = new Metadata();
        headers.put(
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
        applier.apply(headers);
      }
    };
  }

  @Test
  void consumedEventIsReadThroughTheRealGrpcListener() {
    var account = UUID.randomUUID();
    var outcome =
        context
            .getBean(ApplyIdentityLinkedService.class)
            .apply(
                IdentityLinkedEvent.of(
                    UUID.randomUUID(), account, "CITIZEN", "PENDING", 1, Instant.now()));
    assertThat(outcome).isEqualTo(ApplyOutcome.APPLIED);

    var stub =
        CitizenProfileServiceGrpc.newBlockingStub(channel)
            .withCallCredentials(bearer("synthetic-boot-token"));
    var response =
        stub.myProfile(MyProfileRequest.newBuilder().setAccountRef(account.toString()).build());

    assertThat(response.getStatus()).isEqualTo("PENDING");
    assertThat(response.getAccountRef()).isEqualTo(account.toString());
  }

  @Test
  void callWithoutCredentialIsRejectedByTheRealListener() {
    var stub = CitizenProfileServiceGrpc.newBlockingStub(channel);
    var request = MyProfileRequest.newBuilder().setAccountRef(UUID.randomUUID().toString()).build();
    try {
      stub.myProfile(request);
      throw new AssertionError("expected UNAUTHENTICATED");
    } catch (StatusRuntimeException failure) {
      assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED);
    }
  }
}
