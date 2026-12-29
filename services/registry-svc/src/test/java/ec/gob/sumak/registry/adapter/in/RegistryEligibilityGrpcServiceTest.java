package ec.gob.sumak.registry.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.registry.v1.CheckEligibilityRequest;
import ec.gob.sumak.contracts.registry.v1.RegistryEligibilityGrpc;
import ec.gob.sumak.registry.adapter.TestTelemetry;
import ec.gob.sumak.registry.application.CheckEligibilityService;
import ec.gob.sumak.registry.application.port.HmacKeyProvider;
import ec.gob.sumak.registry.application.port.IdempotencyEntry;
import ec.gob.sumak.registry.application.port.IdempotencyStore;
import ec.gob.sumak.registry.application.port.RegistryRecordRepository;
import ec.gob.sumak.registry.application.port.RegistryStoreException;
import ec.gob.sumak.registry.application.port.ValidationRepository;
import ec.gob.sumak.registry.domain.RegistryRecord;
import ec.gob.sumak.registry.domain.RegistryValidation;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.MetadataUtils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** The gRPC contract of CheckEligibility, including its refusals and the no-PII guarantee. */
class RegistryEligibilityGrpcServiceTest {
  private static final String TOKEN = "synthetic-service-token";
  private static final String DOC = "0000000001";
  private final Map<String, RegistryRecord> records = new HashMap<>();
  private final Map<UUID, RegistryValidation> validations = new HashMap<>();
  private final Map<String, IdempotencyEntry> entries = new HashMap<>();
  private boolean padronDown;
  private Server server;
  private ManagedChannel channel;
  private TestTelemetry otel;
  private ListAppender<ILoggingEvent> logs;
  private Logger root;

  @BeforeEach
  void start() throws Exception {
    otel = new TestTelemetry();
    root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    logs = new ListAppender<>();
    logs.start();
    root.addAppender(logs);
    HmacKeyProvider hmac = RegistryEligibilityGrpcServiceTest::hmac;
    RegistryRecordRepository recordRepo =
        new RegistryRecordRepository() {
          public void addAll(Collection<RegistryRecord> r) {}

          public Optional<RegistryRecord> findByBatchAndDocumentHmac(UUID b, String h) {
            return Optional.empty();
          }

          public Optional<RegistryRecord> findLatestByDocumentHmac(String h) {
            if (padronDown) {
              throw new RegistryStoreException(new RuntimeException("down"));
            }
            return Optional.ofNullable(records.get(h));
          }

          public long countByBatch(UUID b) {
            return 0;
          }
        };
    ValidationRepository validationRepo =
        new ValidationRepository() {
          public void add(RegistryValidation v) {
            validations.put(v.id(), v);
          }

          public Optional<RegistryValidation> findById(UUID id) {
            return Optional.ofNullable(validations.get(id));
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
    var useCase =
        new CheckEligibilityService(
            recordRepo,
            validationRepo,
            idem,
            hmac,
            new Direct(),
            Clock.systemUTC(),
            Duration.ofMinutes(5));
    var service = new RegistryEligibilityGrpcService(useCase, otel.telemetry);
    var name = "registry-" + UUID.randomUUID();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(service, new RegistryCredentialInterceptor(TOKEN)))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
  }

  /** Runs the work directly. */
  private static final class Direct implements ec.gob.sumak.registry.application.port.UnitOfWork {
    @Override
    public <T> T execute(Supplier<T> work) {
      return work.get();
    }
  }

  @AfterEach
  void stop() {
    root.detachAppender(logs);
    channel.shutdownNow();
    server.shutdownNow();
    otel.close();
  }

  private static String hmac(String document) {
    return "b".repeat(56) + String.format("%08x", document.hashCode());
  }

  private void enroll() {
    records.put(
        hmac(DOC),
        RegistryRecord.create(
            UUID.randomUUID(),
            UUID.randomUUID(),
            hmac(DOC),
            new byte[] {1},
            new byte[] {2},
            LocalDate.parse("1990-01-01"),
            UUID.randomUUID(),
            LocalDate.parse("2020-01-01"),
            null,
            Instant.now()));
  }

  private RegistryEligibilityGrpc.RegistryEligibilityBlockingStub stub(String token) {
    var headers = new Metadata();
    if (token != null) {
      headers.put(
          Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    }
    return RegistryEligibilityGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private static CheckEligibilityRequest request(String key, String proof) {
    return CheckEligibilityRequest.newBuilder()
        .setDocument(DOC)
        .setPurpose("VOTE")
        .setRuleRef(UUID.randomUUID().toString())
        .setProofRef(proof)
        .setRequestKey(key)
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
  void allowReturnsOnlyDecisionReferenceAndExpiry() {
    enroll();
    var response = stub(TOKEN).checkEligibility(request(UUID.randomUUID().toString(), "proof-1"));
    assertThat(response.getDecision()).isEqualTo("ALLOW");
    assertThat(UUID.fromString(response.getValidationRef())).isNotNull();
    assertThat(response.hasExpiresAt()).isTrue();
    assertThat(response.getAllFields()).hasSize(3);
  }

  @Test
  void unknownDocumentIsDenyNotAnError() {
    var response = stub(TOKEN).checkEligibility(request(UUID.randomUUID().toString(), "proof-1"));
    assertThat(response.getDecision()).isEqualTo("DENY");
    assertThat(response.hasExpiresAt()).isFalse();
  }

  @Test
  void padronUnavailableIsPendingWithNoReference() {
    padronDown = true;
    var response = stub(TOKEN).checkEligibility(request(UUID.randomUUID().toString(), "proof-1"));
    assertThat(response.getDecision()).isEqualTo("PENDING");
    assertThat(response.getValidationRef()).isEmpty();
  }

  @Test
  void callsWithoutOrWithWrongCredentialAreRefused() {
    for (var token : new String[] {null, "wrong"}) {
      assertThatThrownBy(
              () -> stub(token).checkEligibility(request(UUID.randomUUID().toString(), "p")))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.UNAUTHENTICATED));
    }
  }

  @Test
  void invalidInputsAreInvalidArgument() {
    var bad =
        List.of(
            request("not-a-uuid", "p"),
            request(UUID.randomUUID().toString(), "p").toBuilder().setPurpose("ADMIN").build(),
            request(UUID.randomUUID().toString(), "p").toBuilder().setRuleRef("x").build(),
            request(UUID.randomUUID().toString(), "p").toBuilder().setDocument("12").build());
    for (var request : bad) {
      assertThatThrownBy(() -> stub(TOKEN).checkEligibility(request))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              e -> assertThat(e.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT));
    }
  }

  @Test
  void sameKeyWithOtherContentIsFailedPreconditionConflict() {
    enroll();
    var key = UUID.randomUUID().toString();
    var first = request(key, "proof-1");
    stub(TOKEN).checkEligibility(first);
    assertThat(stub(TOKEN).checkEligibility(first).getDecision()).isEqualTo("ALLOW");
    assertThatThrownBy(() -> stub(TOKEN).checkEligibility(request(key, "proof-2")))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            e -> {
              assertThat(e.getStatus().getCode()).isEqualTo(Code.FAILED_PRECONDITION);
              assertThat(reason(e)).isEqualTo("IDEMPOTENCY_CONFLICT");
            });
  }

  @Test
  void documentNeverAppearsInLogsOrSpans() {
    enroll();
    stub(TOKEN).checkEligibility(request(UUID.randomUUID().toString(), "proof-1"));
    assertThatThrownBy(() -> stub(TOKEN).checkEligibility(request("bad", "p")));
    assertThat(logs.list).isNotEmpty();
    assertThat(logs.list)
        .allSatisfy(
            event -> {
              assertThat(event.getFormattedMessage()).doesNotContain(DOC);
              assertThat(String.valueOf(event.getKeyValuePairs())).doesNotContain(DOC);
            });
    assertThat(otel.exporter.getFinishedSpanItems())
        .isNotEmpty()
        .allSatisfy(span -> assertThat(span.toString()).doesNotContain(DOC));
  }
}
