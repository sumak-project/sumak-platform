package ec.gob.sumak.ballot.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.ByteString;
import com.google.protobuf.Timestamp;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotService;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotServiceTest.FakeIdempotency;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotServiceTest.FakeSnapshots;
import ec.gob.sumak.ballot.application.SealBallotSetService;
import ec.gob.sumak.ballot.application.SealBallotSetServiceTest.FakeBallots;
import ec.gob.sumak.ballot.application.SealBallotSetServiceTest.FakeOutbox;
import ec.gob.sumak.ballot.application.SealBallotSetServiceTest.FakeSeals;
import ec.gob.sumak.ballot.application.port.UnitOfWork;
import ec.gob.sumak.contracts.ballot.v1.BallotOption;
import ec.gob.sumak.contracts.ballot.v1.InstallBallotSnapshotRequest;
import ec.gob.sumak.contracts.ballot.v1.SealBallotSetRequest;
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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
  private FakeSeals seals;
  private FakeOutbox outbox;
  private FakeIdempotency idempotency;
  // Deadline of request(): 1_800_030_000 s; the clock is after it by default.
  private Instant now = Instant.ofEpochSecond(1_800_030_001L);

  @BeforeEach
  void start() throws Exception {
    snapshots = new FakeSnapshots();
    seals = new FakeSeals();
    outbox = new FakeOutbox();
    idempotency = new FakeIdempotency();
    var unit =
        new UnitOfWork() {
          @Override
          public <T> T execute(Supplier<T> work) {
            return work.get();
          }
        };
    var clock =
        new Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return now;
          }
        };
    var service =
        new BallotGrpcService(
            new InstallBallotSnapshotService(snapshots, idempotency, unit),
            new SealBallotSetService(
                snapshots, seals, new FakeBallots(), outbox, idempotency, unit, clock));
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

  private static SealBallotSetRequest.Builder sealRequest(String hash) {
    return SealBallotSetRequest.newBuilder()
        .setCommandId(UUID.randomUUID().toString())
        .setProcessRef("11111111-1111-4111-8111-111111111111")
        .setSnapshotHash(hash);
  }

  private static void assertRejected(
      StatusRuntimeException failure, Status.Code code, String expectedReason) {
    assertThat(failure.getStatus().getCode()).isEqualTo(code);
    assertThat(reason(failure)).isEqualTo(expectedReason);
  }

  @Test
  void sealsAClosedSetAndAnswersVersionManifestCountAndState() {
    stub.installBallotSnapshot(request("a".repeat(64)).build());
    var response = stub.sealBallotSet(sealRequest("a".repeat(64)).build());
    assertThat(response.getSealVersion()).isEqualTo(1);
    assertThat(response.getManifestHash()).matches("[0-9a-f]{64}");
    assertThat(response.getCount()).isZero();
    assertThat(response.getState()).isEqualTo("SEALED");
    assertThat(outbox.events).hasSize(1);
  }

  @Test
  void sealRetryWithTheSameCommandReturnsTheSameAnswer() {
    stub.installBallotSnapshot(request("a".repeat(64)).build());
    var seal = sealRequest("a".repeat(64)).build();
    var first = stub.sealBallotSet(seal);
    assertThat(stub.sealBallotSet(seal)).isEqualTo(first);
    assertThat(outbox.events).hasSize(1);
  }

  @Test
  void sealBeforeTheDeadlineIsFailedPreconditionBallotSetNotClosed() {
    stub.installBallotSnapshot(request("a".repeat(64)).build());
    now = Instant.ofEpochSecond(1_800_029_999L);
    assertThatThrownBy(() -> stub.sealBallotSet(sealRequest("a".repeat(64)).build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertRejected(failure, Status.Code.FAILED_PRECONDITION, "BALLOT_SET_NOT_CLOSED"));
    assertThat(seals.stored).isEmpty();
  }

  @Test
  void sealOfAnUnknownProcessIsNotFound() {
    assertThatThrownBy(() -> stub.sealBallotSet(sealRequest("a".repeat(64)).build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> assertRejected(failure, Status.Code.NOT_FOUND, "PROCESS_NOT_FOUND"));
  }

  @Test
  void sealWithAnotherSnapshotHashIsSnapshotConflict() {
    stub.installBallotSnapshot(request("a".repeat(64)).build());
    assertThatThrownBy(() -> stub.sealBallotSet(sealRequest("b".repeat(64)).build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertRejected(failure, Status.Code.FAILED_PRECONDITION, "SNAPSHOT_CONFLICT"));
  }

  @Test
  void sealCommandReusedWithOtherContentIsIdempotencyConflict() {
    stub.installBallotSnapshot(request("a".repeat(64)).build());
    var seal = sealRequest("a".repeat(64)).build();
    stub.sealBallotSet(seal);
    var other = seal.toBuilder().setSnapshotHash("b".repeat(64)).build();
    assertThatThrownBy(() -> stub.sealBallotSet(other))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertRejected(failure, Status.Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT"));
  }

  @Test
  void malformedSealRequestIsInvalidArgument() {
    for (var bad :
        new SealBallotSetRequest[] {
          sealRequest("a".repeat(64)).setCommandId("not-a-uuid").build(),
          sealRequest("a".repeat(64)).setProcessRef("").build(),
          sealRequest("short").build(),
        }) {
      assertThatThrownBy(() -> stub.sealBallotSet(bad))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              failure -> assertRejected(failure, Status.Code.INVALID_ARGUMENT, "INVALID_REQUEST"));
    }
  }

  @Test
  void aSealedProcessKeepsItsStateWhenTheSnapshotIsInstalledAgain() {
    var install = request("a".repeat(64)).build();
    stub.installBallotSnapshot(install);
    stub.sealBallotSet(sealRequest("a".repeat(64)).build());
    var again = stub.installBallotSnapshot(request("a".repeat(64)).build());
    assertThat(again.getState()).isEqualTo("SEALED");
    assertThat(snapshots.stored.values()).allMatch(s -> s.sealedVersion() != null);
  }

  @Test
  void sealWithoutTheServiceCredentialIsUnauthenticated() {
    var anonymous = VoteBallotGrpc.newBlockingStub(channel);
    assertThatThrownBy(() -> anonymous.sealBallotSet(sealRequest("a".repeat(64)).build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
    assertThat(seals.stored).isEmpty();
  }
}
