package ec.gob.sumak.voteeligibility.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessAdminGrpc;
import ec.gob.sumak.voteeligibility.adapter.TestTelemetry;
import ec.gob.sumak.voteeligibility.application.CreateVoteProcessService;
import ec.gob.sumak.voteeligibility.application.InMemoryStores;
import ec.gob.sumak.voteeligibility.application.OpenVoteProcessService;
import ec.gob.sumak.voteeligibility.application.port.BallotInstallRequest;
import ec.gob.sumak.voteeligibility.application.port.BallotRejectedException;
import ec.gob.sumak.voteeligibility.application.port.BallotSnapshotInstaller;
import ec.gob.sumak.voteeligibility.application.port.BallotUnavailableException;
import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshot;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.MetadataUtils;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The gRPC contract of OpenVoteProcess (in-process, in-memory ports, fake ballot). */
class OpenVoteProcessGrpcTest {
  private static final String TOKEN = "synthetic-service-token";
  private static final String HASH = "c".repeat(64);
  private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");

  private final InMemoryStores stores = new InMemoryStores();
  private final List<BallotInstallRequest> installs = new ArrayList<>();
  private RuntimeException ballotFailure;
  private VoteEligibilityGrpcServer server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() {
    otel = new TestTelemetry();
    BallotSnapshotInstaller installer =
        request -> {
          installs.add(request);
          if (ballotFailure != null) {
            throw ballotFailure;
          }
        };
    var open =
        new OpenVoteProcessService(
            stores.repository,
            stores.idempotency,
            stores.unitOfWork,
            stores.outbox,
            process ->
                new EligibilitySnapshot(
                    "s".getBytes(StandardCharsets.UTF_8),
                    HASH,
                    "k".getBytes(StandardCharsets.UTF_8)),
            installer,
            Clock.fixed(NOW, java.time.ZoneOffset.UTC));
    var create =
        new CreateVoteProcessService(
            stores.repository, stores.idempotency, stores.unitOfWork, Clock.systemUTC());
    var name = "vote-eligibility-open-" + UUID.randomUUID();
    server =
        new VoteEligibilityGrpcServer(
            InProcessServerBuilder.forName(name).directExecutor(),
            new VoteProcessAdminGrpcService(create, open, null, null, otel.telemetry),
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

  private VoteProcess draft() {
    var option =
        VoteOption.create(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Park", NOW);
    var process =
        VoteProcess.draft(
            UUID.randomUUID(),
            "Budget 2027",
            Instant.parse("2027-01-10T08:00:00Z"),
            Instant.parse("2027-01-12T20:00:00Z"),
            UUID.randomUUID(),
            "blind-v0",
            null,
            List.of(option),
            NOW);
    stores.processes.put(process.id(), process);
    return process;
  }

  private static OpenVoteProcessRequest request(String command, VoteProcess process, long version) {
    return OpenVoteProcessRequest.newBuilder()
        .setCommandId(command)
        .setProcessId(process.id().toString())
        .setExpectedVersion(version)
        .build();
  }

  private static ErrorInfo info(StatusRuntimeException failure) {
    return StatusProto.fromThrowable(failure).getDetailsList().stream()
        .filter(d -> d.is(ErrorInfo.class))
        .map(
            d -> {
              try {
                return d.unpack(ErrorInfo.class);
              } catch (Exception e) {
                throw new IllegalStateException(e);
              }
            })
        .findFirst()
        .orElseThrow();
  }

  private void assertFailure(OpenVoteProcessRequest request, Code code, String reason) {
    assertThatThrownBy(() -> stub(TOKEN).openVoteProcess(request))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> {
              assertThat(e.getStatus().getCode()).isEqualTo(code);
              assertThat(info(e).getReason()).isEqualTo(reason);
            });
  }

  @Test
  void opensADraftProcess() {
    var process = draft();
    OpenVoteProcessResponse response =
        stub(TOKEN).openVoteProcess(request(UUID.randomUUID().toString(), process, 1));
    assertThat(response.getProcessId()).isEqualTo(process.id().toString());
    assertThat(response.getStatus()).isEqualTo("OPEN");
    assertThat(response.getRowVersion()).isEqualTo(2L);
    assertThat(response.getSnapshotHash()).isEqualTo(HASH);
    assertThat(installs).hasSize(1);
  }

  @Test
  void retryWithTheSameCommandIdReturnsTheSameAnswerWithoutAnotherInstall() {
    var process = draft();
    var command = UUID.randomUUID().toString();
    var first = stub(TOKEN).openVoteProcess(request(command, process, 1));
    var second = stub(TOKEN).openVoteProcess(request(command, process, 1));
    assertThat(second).isEqualTo(first);
    assertThat(installs).hasSize(1);
  }

  @Test
  void ballotRejectionIsAFailedPreconditionWithTheBallotReason() {
    var process = draft();
    ballotFailure = new BallotRejectedException("SNAPSHOT_CONFLICT");
    assertThatThrownBy(
            () -> stub(TOKEN).openVoteProcess(request(UUID.randomUUID().toString(), process, 1)))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> {
              assertThat(e.getStatus().getCode()).isEqualTo(Code.FAILED_PRECONDITION);
              assertThat(info(e).getReason()).isEqualTo("BALLOT_REJECTED");
              assertThat(info(e).getMetadataMap())
                  .containsEntry("ballot_reason", "SNAPSHOT_CONFLICT");
            });
  }

  @Test
  void ballotOutageIsUnavailable() {
    var process = draft();
    ballotFailure = new BallotUnavailableException();
    assertFailure(
        request(UUID.randomUUID().toString(), process, 1), Code.UNAVAILABLE, "BALLOT_UNAVAILABLE");
  }

  @Test
  void unknownProcessIsNotFound() {
    var ghost = draft();
    stores.processes.clear();
    assertFailure(
        request(UUID.randomUUID().toString(), ghost, 1), Code.NOT_FOUND, "PROCESS_NOT_FOUND");
  }

  @Test
  void aProcessAlreadyOpenIsAFailedPrecondition() {
    var process = draft();
    stub(TOKEN).openVoteProcess(request(UUID.randomUUID().toString(), process, 1));
    assertFailure(
        request(UUID.randomUUID().toString(), process, 2),
        Code.FAILED_PRECONDITION,
        "PROCESS_NOT_DRAFT");
  }

  @Test
  void staleVersionIsAborted() {
    var process = draft();
    assertFailure(
        request(UUID.randomUUID().toString(), process, 9), Code.ABORTED, "VERSION_CONFLICT");
  }

  @Test
  void commandIdReusedForAnotherProcessIsAnIdempotencyConflict() {
    var first = draft();
    var other = draft();
    var command = UUID.randomUUID().toString();
    stub(TOKEN).openVoteProcess(request(command, first, 1));
    assertFailure(request(command, other, 1), Code.FAILED_PRECONDITION, "IDEMPOTENCY_CONFLICT");
  }

  @Test
  void malformedInputIsInvalidArgument() {
    var process = draft();
    for (var bad :
        List.of(
            request("not-a-uuid", process, 1),
            OpenVoteProcessRequest.newBuilder()
                .setCommandId(UUID.randomUUID().toString())
                .setProcessId("not-a-uuid")
                .setExpectedVersion(1)
                .build(),
            request(UUID.randomUUID().toString(), process, 0),
            OpenVoteProcessRequest.getDefaultInstance())) {
      assertFailure(bad, Code.INVALID_ARGUMENT, "INVALID_REQUEST");
    }
    assertThat(installs).isEmpty();
  }

  @Test
  void missingOrWrongCredentialIsUnauthenticated() {
    var process = draft();
    var request = request(UUID.randomUUID().toString(), process, 1);
    assertThatThrownBy(() -> stub(null).openVoteProcess(request))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAUTHENTICATED));
    assertThatThrownBy(() -> stub("wrong").openVoteProcess(request))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAUTHENTICATED));
    assertThat(installs).isEmpty();
  }

  /** Security: the contract carries only process-level fields, never a voter identifier. */
  @Test
  void contractMessagesCarryNoVoterIdentifier() {
    var sensitive =
        "(?i).*(cedula|document|national|name|birth|latitude|longitude|gps|jwt|subject|token|password"
            + "|secret|pseudonym|voter|citizen|account|photo).*";
    for (var descriptor :
        List.of(OpenVoteProcessRequest.getDescriptor(), OpenVoteProcessResponse.getDescriptor())) {
      descriptor.getFields().forEach(f -> assertThat(f.getName()).doesNotMatch(sensitive));
    }
  }
}
