package ec.gob.sumak.voteeligibility.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.ballot.v1.InstallBallotSnapshotRequest;
import ec.gob.sumak.contracts.ballot.v1.InstallBallotSnapshotResponse;
import ec.gob.sumak.contracts.ballot.v1.VoteBallotGrpc;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.voteeligibility.application.port.BallotInstallRequest;
import ec.gob.sumak.voteeligibility.application.port.BallotRejectedException;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshot;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.StreamObserver;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Outbound adapter of InstallBallotSnapshot against an in-process fake urna. */
class GrpcBallotSnapshotInstallerTest {
  private static final String TOKEN = "synthetic-ballot-token";
  private static final String HASH = "d".repeat(64);
  private static final Metadata.Key<String> AUTHORIZATION =
      Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
  private static final Metadata.Key<String> CORRELATION =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);

  private final AtomicReference<InstallBallotSnapshotRequest> received = new AtomicReference<>();
  private final AtomicReference<Metadata> headers = new AtomicReference<>();
  private final AtomicReference<RuntimeException> failure = new AtomicReference<>();
  private final AtomicReference<InstallBallotSnapshotResponse> answer = new AtomicReference<>();
  private io.grpc.Server server;
  private io.grpc.ManagedChannel channel;
  private GrpcBallotSnapshotInstaller installer;

  @BeforeEach
  void start() throws Exception {
    answer.set(
        InstallBallotSnapshotResponse.newBuilder()
            .setAccepted(true)
            .setSnapshotHash(HASH)
            .setState("READY")
            .build());
    var fake =
        new VoteBallotGrpc.VoteBallotImplBase() {
          @Override
          public void installBallotSnapshot(
              InstallBallotSnapshotRequest request,
              StreamObserver<InstallBallotSnapshotResponse> out) {
            received.set(request);
            if (failure.get() != null) {
              out.onError(failure.get());
              return;
            }
            out.onNext(answer.get());
            out.onCompleted();
          }
        };
    var capture =
        new ServerInterceptor() {
          @Override
          public <Q, R> ServerCall.Listener<Q> interceptCall(
              ServerCall<Q, R> call, Metadata md, ServerCallHandler<Q, R> next) {
            headers.set(md);
            return next.startCall(call, md);
          }
        };
    var name = "ballot-" + UUID.randomUUID();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(ServerInterceptors.intercept(fake, capture))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    installer = new GrpcBallotSnapshotInstaller(channel, TOKEN, Duration.ofSeconds(2));
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
  }

  private static BallotInstallRequest request() {
    return new BallotInstallRequest(
        UUID.randomUUID(),
        UUID.randomUUID(),
        new EligibilitySnapshot(
            "signed".getBytes(StandardCharsets.UTF_8),
            HASH,
            "key".getBytes(StandardCharsets.UTF_8)),
        List.of(
            new BallotInstallRequest.Option(UUID.randomUUID(), UUID.randomUUID()),
            new BallotInstallRequest.Option(UUID.randomUUID(), null)),
        Instant.parse("2027-01-10T08:00:00Z"),
        Instant.parse("2027-01-12T20:00:00Z"),
        "blind-v0",
        UUID.randomUUID().toString());
  }

  private static RuntimeException failed(Status.Code code, String reason) {
    var info = ErrorInfo.newBuilder().setDomain("ballot.sumak").setReason(reason).build();
    return StatusProto.toStatusRuntimeException(
        com.google.rpc.Status.newBuilder()
            .setCode(code.value())
            .setMessage(reason)
            .addDetails(Any.pack(info))
            .build());
  }

  @Test
  void sendsEveryContractFieldWithTheServiceCredential() {
    var request = request();
    installer.install(request);

    var sent = received.get();
    assertThat(sent.getCommandId()).isEqualTo(request.commandId().toString());
    assertThat(sent.getProcessRef()).isEqualTo(request.processRef().toString());
    assertThat(sent.getSnapshotHash()).isEqualTo(HASH);
    assertThat(sent.getSignedSnapshot().toStringUtf8()).isEqualTo("signed");
    assertThat(sent.getPublicKey().toStringUtf8()).isEqualTo("key");
    assertThat(sent.getProtocolVersion()).isEqualTo("blind-v0");
    assertThat(sent.getRuleVersion()).isEqualTo(request.ruleVersion());
    assertThat(sent.getOpensAt().getSeconds()).isEqualTo(request.opensAt().getEpochSecond());
    assertThat(sent.getClosesAt().getSeconds()).isEqualTo(request.closesAt().getEpochSecond());
    assertThat(sent.getOptionsList()).hasSize(2);
    assertThat(sent.getOptions(0).getOptionRef())
        .isEqualTo(request.options().get(0).optionRef().toString());
    assertThat(sent.getOptions(0).getTerritoryRef())
        .isEqualTo(request.options().get(0).territoryRef().toString());
    assertThat(sent.getOptions(1).getTerritoryRef()).isEmpty();
    assertThat(headers.get().get(AUTHORIZATION)).isEqualTo("Bearer " + TOKEN);
  }

  @Test
  void forwardsTheCorrelationIdButNoTraceContext() {
    try (var ignored = CorrelationId.open("corr-123")) {
      installer.install(request());
    }
    assertThat(headers.get().get(CORRELATION)).isEqualTo("corr-123");
    assertThat(
            headers
                .get()
                .containsKey(Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER)))
        .isFalse();
  }

  @Test
  void notAcceptedAnswerIsARejection() {
    answer.set(InstallBallotSnapshotResponse.newBuilder().setAccepted(false).build());
    assertThatThrownBy(() -> installer.install(request()))
        .isInstanceOfSatisfying(
            BallotRejectedException.class, e -> assertThat(e.reason()).isEqualTo("NOT_ACCEPTED"));
  }

  @Test
  void snapshotConflictIsARejectionWithTheBallotReason() {
    failure.set(failed(Status.Code.FAILED_PRECONDITION, "SNAPSHOT_CONFLICT"));
    assertThatThrownBy(() -> installer.install(request()))
        .isInstanceOfSatisfying(
            BallotRejectedException.class,
            e -> assertThat(e.reason()).isEqualTo("SNAPSHOT_CONFLICT"));
  }

  @Test
  void invalidArgumentIsARejection() {
    failure.set(failed(Status.Code.INVALID_ARGUMENT, "INVALID_REQUEST"));
    assertThatThrownBy(() -> installer.install(request()))
        .isInstanceOfSatisfying(
            BallotRejectedException.class,
            e -> assertThat(e.reason()).isEqualTo("INVALID_REQUEST"));
  }

  @Test
  void outagesAndCredentialProblemsAreUnavailable() {
    for (var code :
        List.of(
            Status.Code.UNAVAILABLE,
            Status.Code.DEADLINE_EXCEEDED,
            Status.Code.UNAUTHENTICATED,
            Status.Code.INTERNAL)) {
      failure.set(failed(code, code.name()));
      assertThatThrownBy(() -> installer.install(request()))
          .as(code.name())
          .isInstanceOf(BallotUnavailableException.class);
    }
  }
}
