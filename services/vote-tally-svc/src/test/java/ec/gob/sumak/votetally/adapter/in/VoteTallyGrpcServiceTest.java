package ec.gob.sumak.votetally.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.votetally.v1.RegisterTallyRunRequest;
import ec.gob.sumak.contracts.votetally.v1.VoteTallyGrpc;
import ec.gob.sumak.votetally.adapter.TestTelemetry;
import ec.gob.sumak.votetally.application.RegisterTallyRunService;
import ec.gob.sumak.votetally.application.port.IdempotencyEntry;
import ec.gob.sumak.votetally.application.port.IdempotencyStore;
import ec.gob.sumak.votetally.application.port.TallyRunRepository;
import ec.gob.sumak.votetally.application.port.TallyStoreException;
import ec.gob.sumak.votetally.application.port.UnitOfWork;
import ec.gob.sumak.votetally.domain.TallyRun;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The gRPC contract of RegisterTallyRun (contract test over an in-process server). */
class VoteTallyGrpcServiceTest {
  private static final String TOKEN = "synthetic-tally-token";
  private static final String HASH = "a".repeat(64);
  private final Map<UUID, TallyRun> runs = new HashMap<>();
  private final Map<String, IdempotencyEntry> entries = new HashMap<>();
  private boolean storeDown;
  private VoteTallyGrpcServer server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() {
    otel = new TestTelemetry();
    var repo =
        new TallyRunRepository() {
          public Optional<TallyRun> findById(UUID id) {
            return Optional.ofNullable(runs.get(id));
          }

          public Optional<TallyRun> findByNaturalKey(UUID p, int s, String a) {
            return runs.values().stream()
                .filter(r -> r.processRef().equals(p) && r.sealVersion() == s)
                .filter(r -> r.algorithmVersion().equals(a))
                .findFirst();
          }

          public boolean add(TallyRun run) {
            if (storeDown) {
              throw new TallyStoreException(new RuntimeException("down"));
            }
            return runs.putIfAbsent(run.id(), run) == null;
          }
        };
    var idem =
        new IdempotencyStore() {
          public Optional<IdempotencyEntry> find(String s, String o, UUID c) {
            return Optional.ofNullable(entries.get(s + o + c));
          }

          public boolean register(IdempotencyEntry e) {
            return entries.putIfAbsent(e.scopeKey() + e.operation() + e.commandId(), e) == null;
          }
        };
    var direct =
        new UnitOfWork() {
          public <T> T execute(Supplier<T> work) {
            return work.get();
          }
        };
    var useCase = new RegisterTallyRunService(repo, idem, direct, Clock.systemUTC());
    var name = "vote-tally-" + UUID.randomUUID();
    server =
        new VoteTallyGrpcServer(
            InProcessServerBuilder.forName(name).directExecutor(),
            new VoteTallyGrpcService(useCase, otel.telemetry),
            new VoteTallyCredentialInterceptor(TOKEN),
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

  private VoteTallyGrpc.VoteTallyBlockingStub stub(String token) {
    var headers = new Metadata();
    if (token != null) {
      headers.put(
          Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    }
    return VoteTallyGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private static RegisterTallyRunRequest request(
      String command, String process, int seal, String hash, String algorithm) {
    return RegisterTallyRunRequest.newBuilder()
        .setCommandId(command)
        .setProcessRef(process)
        .setSealVersion(seal)
        .setInputSetHash(hash)
        .setAlgorithmVersion(algorithm)
        .build();
  }

  private static RegisterTallyRunRequest valid() {
    return request(
        UUID.randomUUID().toString(), UUID.randomUUID().toString(), 1, HASH, "scoring-3-2-1.v1");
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

  @Test
  void newRequestReturnsRunIdAndPending() {
    var response = stub(TOKEN).registerTallyRun(valid());
    assertThat(UUID.fromString(response.getTallyRunId())).isNotNull();
    assertThat(response.getStatus()).isEqualTo("PENDING");
    assertThat(runs).hasSize(1);
  }

  @Test
  void replayReturnsTheSameRunAndConflictIsFailedPrecondition() {
    var first = valid();
    var one = stub(TOKEN).registerTallyRun(first);
    var two = stub(TOKEN).registerTallyRun(first);
    assertThat(two.getTallyRunId()).isEqualTo(one.getTallyRunId());
    var other = first.toBuilder().setInputSetHash("b".repeat(64)).build();
    assertThatThrownBy(() -> stub(TOKEN).registerTallyRun(other))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> {
              assertThat(e.getStatus().getCode()).isEqualTo(Code.FAILED_PRECONDITION);
              assertThat(reason(e)).isEqualTo("IDEMPOTENCY_CONFLICT");
            });
  }

  @Test
  void invalidInputsAreInvalidArgument() {
    var ok = UUID.randomUUID().toString();
    var bad =
        List.of(
            request("not-a-uuid", ok, 1, HASH, "v1"),
            request(ok, "not-a-uuid", 1, HASH, "v1"),
            request(ok, ok, 0, HASH, "v1"),
            request(ok, ok, 1, "short", "v1"),
            request(ok, ok, 1, "A".repeat(64), "v1"),
            request(ok, ok, 1, HASH, ""),
            request(ok, ok, 1, HASH, "bad version!"),
            request("", "", 0, "", ""));
    for (var request : bad) {
      assertThatThrownBy(() -> stub(TOKEN).registerTallyRun(request))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              e -> {
                assertThat(e.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT);
                assertThat(reason(e)).isEqualTo("INVALID_REQUEST");
              });
    }
    assertThat(runs).isEmpty();
  }

  @Test
  void storeFailureIsUnavailable() {
    storeDown = true;
    assertThatThrownBy(() -> stub(TOKEN).registerTallyRun(valid()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAVAILABLE));
  }

  @Test
  void missingOrWrongCredentialIsUnauthenticated() {
    for (var token : new String[] {null, "wrong"}) {
      assertThatThrownBy(() -> stub(token).registerTallyRun(valid()))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAUTHENTICATED));
    }
    assertThat(runs).isEmpty();
  }

  @Test
  void blankConfiguredCredentialRefusesEveryCall() {
    server.stop();
    var name = "vote-tally-blank-" + UUID.randomUUID();
    var closed =
        new VoteTallyGrpcServer(
            InProcessServerBuilder.forName(name).directExecutor(),
            new VoteTallyGrpcService(null, otel.telemetry),
            new VoteTallyCredentialInterceptor(""),
            Duration.ofSeconds(1));
    closed.start();
    var other = InProcessChannelBuilder.forName(name).directExecutor().build();
    try {
      var headers = new Metadata();
      headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer ");
      var stub =
          VoteTallyGrpc.newBlockingStub(other)
              .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
      assertThatThrownBy(() -> stub.registerTallyRun(valid()))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAUTHENTICATED));
    } finally {
      other.shutdownNow();
      closed.stop();
    }
  }
}
