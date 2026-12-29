package ec.gob.sumak.ballot.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.ByteString;
import com.google.protobuf.Timestamp;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotService;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotServiceTest.FakeIdempotency;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotServiceTest.FakeSnapshots;
import ec.gob.sumak.ballot.application.port.UnitOfWork;
import ec.gob.sumak.contracts.ballot.v1.BallotOption;
import ec.gob.sumak.contracts.ballot.v1.InstallBallotSnapshotRequest;
import ec.gob.sumak.contracts.ballot.v1.VoteBallotGrpc;
import io.grpc.CallCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Contract test of {@code sumak.ballot.v1.VoteBallot} over an in-process channel. */
class BallotGrpcServiceTest {
  private static final String TOKEN = "service-token-for-tests";
  private Server server;
  private ManagedChannel channel;
  private VoteBallotGrpc.VoteBallotBlockingStub stub;
  private FakeSnapshots snapshots;

  @BeforeEach
  void start() throws Exception {
    snapshots = new FakeSnapshots();
    var service =
        new BallotGrpcService(
            new InstallBallotSnapshotService(
                snapshots,
                new FakeIdempotency(),
                new UnitOfWork() {
                  @Override
                  public <T> T execute(Supplier<T> work) {
                    return work.get();
                  }
                }));
    var name = InProcessServerBuilder.generateName();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(service, new BallotCredentialInterceptor(TOKEN)))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    stub = VoteBallotGrpc.newBlockingStub(channel).withCallCredentials(bearer(TOKEN));
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
  }

  private static CallCredentials bearer(String token) {
    return new CallCredentials() {
      @Override
      public void applyRequestMetadata(
          RequestInfo info, Executor executor, MetadataApplier applier) {
        var headers = new Metadata();
        headers.put(
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
        applier.apply(headers);
      }
    };
  }

  private static InstallBallotSnapshotRequest.Builder request(String hash) {
    return InstallBallotSnapshotRequest.newBuilder()
        .setCommandId(UUID.randomUUID().toString())
        .setProcessRef("11111111-1111-4111-8111-111111111111")
        .setSignedSnapshot(ByteString.copyFrom(new byte[] {1}))
        .setSnapshotHash(hash)
        .setPublicKey(ByteString.copyFrom(new byte[] {2}))
        .setOpensAt(Timestamp.newBuilder().setSeconds(1_800_000_000L))
        .setClosesAt(Timestamp.newBuilder().setSeconds(1_800_030_000L))
        .setProtocolVersion("proto-1")
        .setRuleVersion("rule-1")
        .addOptions(BallotOption.newBuilder().setOptionRef(UUID.randomUUID().toString()))
        .addOptions(
            BallotOption.newBuilder()
                .setOptionRef(UUID.randomUUID().toString())
                .setTerritoryRef(UUID.randomUUID().toString()));
  }

  private static String reason(StatusRuntimeException failure) {
    return StatusProto.fromThrowable(failure).getDetailsList().stream()
        .map(
            any -> {
              try {
                return any.unpack(com.google.rpc.ErrorInfo.class).getReason();
              } catch (Exception unreadable) {
                return "";
              }
            })
        .findFirst()
        .orElse("");
  }

  @Test
  void installsASnapshotAndAnswersReady() {
    var response = stub.installBallotSnapshot(request("a".repeat(64)).build());
    assertThat(response.getAccepted()).isTrue();
    assertThat(response.getState()).isEqualTo("READY");
    assertThat(response.getSnapshotHash()).isEqualTo("a".repeat(64));
    assertThat(snapshots.stored).hasSize(1);
  }

  @Test
  void sameCommandReplayReturnsTheSameAnswer() {
    var request = request("a".repeat(64)).build();
    var first = stub.installBallotSnapshot(request);
    assertThat(stub.installBallotSnapshot(request)).isEqualTo(first);
  }

  @Test
  void anotherHashForTheSameProcessIsFailedPreconditionSnapshotConflict() {
    stub.installBallotSnapshot(request("a".repeat(64)).build());
    assertThatThrownBy(() -> stub.installBallotSnapshot(request("b".repeat(64)).build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
              assertThat(reason(failure)).isEqualTo("SNAPSHOT_CONFLICT");
            });
  }

  @Test
  void sameCommandWithOtherContentIsIdempotencyConflict() {
    var first = request("a".repeat(64)).build();
    stub.installBallotSnapshot(first);
    var other = first.toBuilder().setSnapshotHash("b".repeat(64)).build();
    assertThatThrownBy(() -> stub.installBallotSnapshot(other))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
              assertThat(reason(failure)).isEqualTo("IDEMPOTENCY_CONFLICT");
            });
  }

  @Test
  void malformedInputIsInvalidArgument() {
    for (var bad :
        new InstallBallotSnapshotRequest[] {
          request("a".repeat(64)).setCommandId("not-a-uuid").build(),
          request("a".repeat(64)).setProcessRef("").build(),
          request("short").build(),
          request("a".repeat(64)).clearOptions().build(),
          request("a".repeat(64)).clearOpensAt().build(),
          request("a".repeat(64)).setClosesAt(Timestamp.newBuilder().setSeconds(1)).build(),
        }) {
      assertThatThrownBy(() -> stub.installBallotSnapshot(bad))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              failure -> {
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
                assertThat(reason(failure)).isEqualTo("INVALID_REQUEST");
              });
    }
    assertThat(snapshots.stored).isEmpty();
  }

  @Test
  void callWithoutTheServiceCredentialIsUnauthenticated() {
    var anonymous = VoteBallotGrpc.newBlockingStub(channel);
    assertThatThrownBy(() -> anonymous.installBallotSnapshot(request("a".repeat(64)).build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
    assertThat(snapshots.stored).isEmpty();
  }

  @Test
  void aWrongCredentialIsUnauthenticated() {
    var wrong = VoteBallotGrpc.newBlockingStub(channel).withCallCredentials(bearer("other"));
    assertThatThrownBy(() -> wrong.installBallotSnapshot(request("a".repeat(64)).build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
  }
}
