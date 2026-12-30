package ec.gob.sumak.voteeligibility.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Timestamp;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionInput;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessAdminGrpc;
import ec.gob.sumak.voteeligibility.adapter.TestTelemetry;
import ec.gob.sumak.voteeligibility.application.CreateVoteProcessService;
import ec.gob.sumak.voteeligibility.application.InMemoryStores;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.MetadataUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The gRPC contract of CreateVoteProcess (in-process, in-memory ports, synthetic values). */
class VoteProcessAdminGrpcServiceTest {
  private static final String TOKEN = "synthetic-service-token";
  private final InMemoryStores stores = new InMemoryStores();
  private VoteEligibilityGrpcServer server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() {
    otel = new TestTelemetry();
    var useCase =
        new CreateVoteProcessService(
            stores.repository, stores.idempotency, stores.unitOfWork, Clock.systemUTC());
    var name = "vote-eligibility-" + UUID.randomUUID();
    server =
        new VoteEligibilityGrpcServer(
            InProcessServerBuilder.forName(name).directExecutor(),
            new VoteProcessAdminGrpcService(useCase, null, otel.telemetry),
            new VoteEligibilityCredentialInterceptor(TOKEN),
            Duration.ofSeconds(1));
    server.start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.stop();
    otel.close();
  }

  private VoteProcessAdminGrpc.VoteProcessAdminBlockingStub stub(String token) {
    var headers = new Metadata();
    if (token != null) {
      headers.put(
          Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    }
    return VoteProcessAdminGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private static Timestamp ts(String iso) {
    var i = Instant.parse(iso);
    return Timestamp.newBuilder().setSeconds(i.getEpochSecond()).setNanos(i.getNano()).build();
  }

  private static CreateVoteProcessRequest.Builder valid(String command) {
    return CreateVoteProcessRequest.newBuilder()
        .setCommandId(command)
        .setTitle("Budget 2027")
        .setOpensAt(ts("2027-01-10T08:00:00Z"))
        .setClosesAt(ts("2027-01-12T20:00:00Z"))
        .setRuleRef(UUID.randomUUID().toString())
        .setProtocolVersion("blind-v0")
        .addOptions(
            VoteOptionInput.newBuilder()
                .setProgramRef(UUID.randomUUID().toString())
                .setParishRef(UUID.randomUUID().toString())
                .setDisplayLabel("Park renovation"));
  }

  private static String reason(StatusRuntimeException failure) {
    return StatusProto.fromThrowable(failure).getDetailsList().stream()
        .filter(d -> d.is(ErrorInfo.class))
        .map(
            d -> {
              try {
                return d.unpack(ErrorInfo.class).getReason();
              } catch (Exception e) {
                throw new IllegalStateException(e);
              }
            })
        .findFirst()
        .orElse("");
  }

  private static void assertCode(Runnable call, Code code) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            StatusRuntimeException.class, e -> assertThat(e.getStatus().getCode()).isEqualTo(code));
  }

  @Test
  void createsADraftProcess() {
    var response = stub(TOKEN).createVoteProcess(valid(UUID.randomUUID().toString()).build());
    assertThat(UUID.fromString(response.getProcessId())).isNotNull();
    assertThat(response.getStatus()).isEqualTo("DRAFT");
    assertThat(response.getRowVersion()).isEqualTo(1L);
    assertThat(stores.processes).hasSize(1);
  }

  @Test
  void replayReturnsTheSameProcessAndOtherContentIsFailedPrecondition() {
    var command = UUID.randomUUID().toString();
    var request = valid(command).build();
    var first = stub(TOKEN).createVoteProcess(request);
    assertThat(stub(TOKEN).createVoteProcess(request).getProcessId())
        .isEqualTo(first.getProcessId());
    var changed = request.toBuilder().setTitle("Another title").build();
    assertThatThrownBy(() -> stub(TOKEN).createVoteProcess(changed))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> {
              assertThat(e.getStatus().getCode()).isEqualTo(Code.FAILED_PRECONDITION);
              assertThat(reason(e)).isEqualTo("IDEMPOTENCY_CONFLICT");
            });
  }

  @Test
  void structurallyInvalidInputIsInvalidArgument() {
    var id = UUID.randomUUID().toString();
    var invalid =
        java.util.List.of(
            valid("not-a-uuid").build(),
            valid(id).setRuleRef("not-a-uuid").build(),
            valid(id).setTitle(" ").build(),
            valid(id).setClosesAt(ts("2027-01-01T00:00:00Z")).build(),
            valid(id).clearOptions().build(),
            valid(id).setTerritoryVersionRef("not-a-uuid").build(),
            valid(id).clearOpensAt().build(),
            valid(id)
                .clearOptions()
                .addOptions(VoteOptionInput.newBuilder().setProgramRef("").setDisplayLabel("x"))
                .build(),
            CreateVoteProcessRequest.getDefaultInstance());
    for (var request : invalid) {
      assertCode(() -> stub(TOKEN).createVoteProcess(request), Code.INVALID_ARGUMENT);
    }
    assertThat(stores.processes).isEmpty();
  }

  @Test
  void repeatedProgramRefIsInvalidArgument() {
    var program = UUID.randomUUID().toString();
    var option =
        VoteOptionInput.newBuilder().setProgramRef(program).setDisplayLabel("Same program");
    var request =
        valid(UUID.randomUUID().toString()).clearOptions().addOptions(option).addOptions(option);
    assertCode(() -> stub(TOKEN).createVoteProcess(request.build()), Code.INVALID_ARGUMENT);
  }

  @Test
  void storeFailureIsUnavailable() {
    stores.storeDown = true;
    assertCode(
        () -> stub(TOKEN).createVoteProcess(valid(UUID.randomUUID().toString()).build()),
        Code.UNAVAILABLE);
  }

  @Test
  void missingOrWrongCredentialIsUnauthenticated() {
    var request = valid(UUID.randomUUID().toString()).build();
    assertCode(() -> stub(null).createVoteProcess(request), Code.UNAUTHENTICATED);
    assertCode(() -> stub("wrong").createVoteProcess(request), Code.UNAUTHENTICATED);
    assertThat(stores.processes).isEmpty();
  }

  @Test
  void unsetServiceTokenRefusesEveryCall() {
    var name = "vote-eligibility-closed-" + UUID.randomUUID();
    var closed =
        new VoteEligibilityGrpcServer(
            InProcessServerBuilder.forName(name).directExecutor(),
            new VoteProcessAdminGrpcService(
                new CreateVoteProcessService(
                    stores.repository, stores.idempotency, stores.unitOfWork, Clock.systemUTC()),
                null,
                otel.telemetry),
            new VoteEligibilityCredentialInterceptor(""),
            Duration.ofSeconds(1));
    closed.start();
    var closedChannel = InProcessChannelBuilder.forName(name).directExecutor().build();
    try {
      var headers = new Metadata();
      headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer ");
      var stub =
          VoteProcessAdminGrpc.newBlockingStub(closedChannel)
              .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
      assertCode(
          () -> stub.createVoteProcess(valid(UUID.randomUUID().toString()).build()),
          Code.UNAUTHENTICATED);
    } finally {
      closedChannel.shutdownNow();
      closed.stop();
    }
  }
}
