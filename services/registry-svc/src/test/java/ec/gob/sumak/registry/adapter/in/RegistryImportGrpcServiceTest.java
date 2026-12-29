package ec.gob.sumak.registry.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.registry.v1.RegistryEligibilityGrpc;
import ec.gob.sumak.contracts.registry.v1.RegistryImportGrpc;
import ec.gob.sumak.contracts.registry.v1.RequestRegistryImportRequest;
import ec.gob.sumak.registry.adapter.TestTelemetry;
import ec.gob.sumak.registry.application.RequestRegistryImportService;
import ec.gob.sumak.registry.application.port.BatchRepository;
import ec.gob.sumak.registry.application.port.IdempotencyEntry;
import ec.gob.sumak.registry.application.port.IdempotencyStore;
import ec.gob.sumak.registry.application.port.RegistryStoreException;
import ec.gob.sumak.registry.application.port.UnitOfWork;
import ec.gob.sumak.registry.domain.RegistryImportBatch;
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

/** The gRPC contract of RequestRegistryImport, served next to the eligibility service. */
class RegistryImportGrpcServiceTest {
  private static final String IMPORT_TOKEN = "synthetic-import-token";
  private static final String ELIGIBILITY_TOKEN = "synthetic-eligibility-token";
  private static final String DIGEST = "a".repeat(64);
  private final Map<UUID, RegistryImportBatch> batches = new HashMap<>();
  private final Map<String, IdempotencyEntry> entries = new HashMap<>();
  private boolean storeDown;
  private RegistryGrpcServer server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() {
    otel = new TestTelemetry();
    BatchRepository repo =
        new BatchRepository() {
          public Optional<RegistryImportBatch> findById(UUID id) {
            return Optional.ofNullable(batches.get(id));
          }

          public Optional<RegistryImportBatch> findBySourceAndKey(String s, String k) {
            return Optional.empty();
          }

          public void add(RegistryImportBatch batch) {
            if (storeDown) {
              throw new RegistryStoreException(new RuntimeException("down"));
            }
            batches.put(batch.id(), batch);
          }

          public void update(RegistryImportBatch batch) {
            batches.put(batch.id(), batch);
          }
        };
    IdempotencyStore idem =
        new IdempotencyStore() {
          public Optional<IdempotencyEntry> find(String s, String o, UUID c) {
            return Optional.ofNullable(entries.get(s + o + c));
          }

          public boolean register(IdempotencyEntry e) {
            return entries.putIfAbsent(e.scopeKey() + e.operation() + e.commandId(), e) == null;
          }
        };
    UnitOfWork direct =
        new UnitOfWork() {
          public <T> T execute(Supplier<T> work) {
            return work.get();
          }
        };
    var useCase = new RequestRegistryImportService(repo, idem, direct, Clock.systemUTC());
    var name = "registry-import-" + UUID.randomUUID();
    server =
        new RegistryGrpcServer(
            InProcessServerBuilder.forName(name).directExecutor(),
            new RegistryEligibilityGrpcService(null, otel.telemetry),
            new RegistryCredentialInterceptor(ELIGIBILITY_TOKEN),
            new RegistryImportGrpcService(useCase, otel.telemetry),
            new RegistryImportCredentialInterceptor(IMPORT_TOKEN),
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

  private static Metadata auth(String token) {
    var headers = new Metadata();
    if (token != null) {
      headers.put(
          Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    }
    return headers;
  }

  private RegistryImportGrpc.RegistryImportBlockingStub stub(String token) {
    return RegistryImportGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(auth(token)));
  }

  private static RequestRegistryImportRequest request(String command, String media, String digest) {
    return RequestRegistryImportRequest.newBuilder()
        .setCommandId(command)
        .setMediaRef(media)
        .setDigest(digest)
        .build();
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
  void newRequestReturnsBatchIdAndReceived() {
    var response =
        stub(IMPORT_TOKEN)
            .requestRegistryImport(
                request(UUID.randomUUID().toString(), UUID.randomUUID().toString(), DIGEST));
    assertThat(UUID.fromString(response.getBatchId())).isNotNull();
    assertThat(response.getStatus()).isEqualTo("RECEIVED");
    assertThat(batches).hasSize(1);
  }

  @Test
  void replayReturnsTheSameBatchAndConflictIsFailedPrecondition() {
    var command = UUID.randomUUID().toString();
    var media = UUID.randomUUID().toString();
    var first = stub(IMPORT_TOKEN).requestRegistryImport(request(command, media, DIGEST));
    var second = stub(IMPORT_TOKEN).requestRegistryImport(request(command, media, DIGEST));
    assertThat(second.getBatchId()).isEqualTo(first.getBatchId());
    assertThatThrownBy(
            () -> stub(IMPORT_TOKEN).requestRegistryImport(request(command, media, "b".repeat(64))))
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
            request("not-a-uuid", ok, DIGEST),
            request(ok, "not-a-uuid", DIGEST),
            request(ok, ok, "short"),
            request(ok, ok, "A".repeat(64)),
            request("", "", ""));
    for (var request : bad) {
      assertThatThrownBy(() -> stub(IMPORT_TOKEN).requestRegistryImport(request))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT));
    }
    assertThat(batches).isEmpty();
  }

  @Test
  void storeFailureIsUnavailable() {
    storeDown = true;
    assertThatThrownBy(
            () ->
                stub(IMPORT_TOKEN)
                    .requestRegistryImport(
                        request(
                            UUID.randomUUID().toString(), UUID.randomUUID().toString(), DIGEST)))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAVAILABLE));
  }

  @Test
  void eligibilityCredentialCannotCallImportAndViceVersa() {
    var valid = request(UUID.randomUUID().toString(), UUID.randomUUID().toString(), DIGEST);
    assertThatThrownBy(() -> stub(ELIGIBILITY_TOKEN).requestRegistryImport(valid))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAUTHENTICATED));
    assertThatThrownBy(() -> stub(null).requestRegistryImport(valid))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAUTHENTICATED));
    var eligibility =
        RegistryEligibilityGrpc.newBlockingStub(channel)
            .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(auth(IMPORT_TOKEN)));
    assertThatThrownBy(
            () ->
                eligibility.checkEligibility(
                    ec.gob.sumak.contracts.registry.v1.CheckEligibilityRequest
                        .getDefaultInstance()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAUTHENTICATED));
    assertThat(batches).isEmpty();
  }
}
