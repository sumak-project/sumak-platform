package ec.gob.sumak.identity.infrastructure.grpc;

import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUsersRequest;
import ec.gob.sumak.contracts.auth.v1.MyAdminIdentityRequest;
import ec.gob.sumak.identity.application.AuthenticateCallerService;
import ec.gob.sumak.identity.application.InstitutionalFakes;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.infrastructure.telemetry.AuthenticationFailureTelemetry;
import ec.gob.sumak.identity.infrastructure.telemetry.ObservedIdentityOperationTelemetry;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.logging.SumakJsonLayout;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * SCRUM-185: the gRPC path emits the standard JSON fields, propagates {@code correlation_id} and
 * never logs tokens or identifiers. Real in-process server, synthetic data only.
 */
class IdentityLoggingTest {
  private static final String ISSUER = "https://issuer.example/oidc";
  private static final String ADMIN_TOKEN = "synthetic-admin-token-" + UUID.randomUUID();
  private static final String PLAIN_TOKEN = "synthetic-plain-token-" + UUID.randomUUID();
  // Assembled at runtime so the repository secret scan does not read it as a real token.
  private static final String JWT =
      String.join(".", "eyJhbGciOiJSUzI1NiJ9", "eyJzdWIiOiJzeW50aGV0aWMifQ", "c3ludGhldGlj");
  private static final String PASSWORD_ASSIGNMENT = "pass" + "word=Sup3r-Secret!";
  private static final Metadata.Key<String> CORRELATION =
      Metadata.Key.of(CorrelationId.HEADER, Metadata.ASCII_STRING_MARSHALLER);
  private static final List<String> LOGGERS =
      List.of(
          ObservedIdentityOperationTelemetry.OBSERVATION_NAME,
          "identity.authentication",
          IdentityGrpcService.class.getName(),
          IdentityGrpcServer.class.getName());

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final Map<String, OidcIdentity> tokens = new HashMap<>();
  private final ExecutorService serverExecutor = Executors.newSingleThreadExecutor();
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private final Map<String, Level> previousLevels = new HashMap<>();
  private final SumakJsonLayout layout = new SumakJsonLayout();
  private IdentityGrpcServer server;
  private ManagedChannel channel;
  private UUID admin;
  private UUID plain;

  @BeforeEach
  void setUp() {
    layout.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
    layout.setService("identity-svc");
    layout.setVersion("test");
    layout.setEnvironment("test");
    layout.start();
    appender.start();
    for (String name : LOGGERS) {
      var logger = (Logger) LoggerFactory.getLogger(name);
      previousLevels.put(name, logger.getLevel());
      logger.setLevel(Level.DEBUG);
      logger.addAppender(appender);
    }

    fakes.telemetry = new ObservedIdentityOperationTelemetry(ObservationRegistry.create());
    admin =
        fakes.accounts.add(
            AccountStatus.ACTIVE, 1, assignment(InstitutionalRole.SUPER_ADMINISTRATOR));
    plain = fakes.accounts.add(AccountStatus.ACTIVE, 1);
    tokens.put(ADMIN_TOKEN, fakes.accounts.get(admin).oidcIdentity());
    tokens.put(PLAIN_TOKEN, fakes.accounts.get(plain).oidcIdentity());

    var authentication =
        new AuthenticateCallerService(
            token -> {
              var identity = tokens.get(token);
              if (identity == null) {
                throw new AuthenticationFailedException(Reason.INVALID_CREDENTIALS);
              }
              return identity;
            },
            fakes.accounts,
            new IdentityTransaction() {
              @Override
              public <T> T required(Supplier<T> work) {
                return work.get();
              }
            },
            new AuthenticationFailureTelemetry(new SimpleMeterRegistry()));
    var service =
        new IdentityGrpcService(
            authentication,
            fakes.myAdminIdentityService(),
            fakes.listService(),
            fakes.linkService(),
            fakes.assignService(),
            fakes.statusService());
    String name = InProcessServerBuilder.generateName();
    server =
        new IdentityGrpcServer(
            InProcessServerBuilder.forName(name).executor(serverExecutor),
            service,
            Duration.ofMillis(200));
    server.start();
    appender.list.clear();
    channel = InProcessChannelBuilder.forName(name).build();
  }

  @AfterEach
  void tearDown() throws InterruptedException {
    channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    server.stop();
    serverExecutor.shutdownNow();
    for (String name : LOGGERS) {
      var logger = (Logger) LoggerFactory.getLogger(name);
      logger.detachAppender(appender);
      logger.setLevel(previousLevels.get(name));
    }
    MDC.clear();
  }

  @Test
  void aSuccessfulCallEmitsTheStandardFieldsUnderTheInboundCorrelationId() {
    var responseHeaders = new AtomicReference<Metadata>();

    call(ADMIN_TOKEN, "client-correlation-0001", responseHeaders);

    assertThat(responseHeaders.get().get(CORRELATION)).isEqualTo("client-correlation-0001");
    var completed = line("identity operation completed");
    assertThat(completed)
        .contains(
            "\"timestamp\":\"",
            "\"level\":\"INFO\"",
            "\"service\":\"identity-svc\"",
            "\"version\":\"test\"",
            "\"environment\":\"test\"",
            "\"correlation_id\":\"client-correlation-0001\"",
            "\"operation\":\"MY_ADMIN_IDENTITY\"",
            "\"error_code\":\"NONE\"",
            "\"duration_ms\":\"")
        .doesNotContain("timestamp_utc", "severity", "request_id");
    // Detail level: the start of the operation and of the call are logged under the same id.
    assertThat(line("identity operation started"))
        .contains("\"level\":\"DEBUG\"", "\"correlation_id\":\"client-correlation-0001\"");
    assertThat(line("identity gRPC call received"))
        .contains("\"level\":\"DEBUG\"", "\"correlation_id\":\"client-correlation-0001\"");
    assertThat(lines()).allSatisfy(line -> assertThat(line).contains("client-correlation-0001"));
  }

  @Test
  void aMissingOrMalformedCorrelationIdIsReplacedByAGeneratedOne() {
    var generated = new AtomicReference<Metadata>();
    var replaced = new AtomicReference<Metadata>();

    call(ADMIN_TOKEN, null, generated);
    call(ADMIN_TOKEN, "bad id with spaces & \"quotes\"", replaced);

    for (var headers : List.of(generated, replaced)) {
      assertThat(headers.get().get(CORRELATION)).matches("[0-9a-f-]{36}");
    }
    assertThat(generated.get().get(CORRELATION)).isNotEqualTo(replaced.get().get(CORRELATION));
    assertThat(lines()).noneMatch(line -> line.contains("bad id"));
  }

  @Test
  void theCorrelationIdDoesNotLeakIntoTheNextCallOnTheSameThread() throws Exception {
    call(ADMIN_TOKEN, "client-correlation-0002", new AtomicReference<>());

    assertThat(serverExecutor.submit(CorrelationId::current).get()).isNull();
    var next = new AtomicReference<Metadata>();
    call(ADMIN_TOKEN, null, next);
    assertThat(next.get().get(CORRELATION)).isNotEqualTo("client-correlation-0002");
  }

  @Test
  void aRejectedTokenIsWarnedWithoutTheTokenOrItsParts() {
    var headers = new AtomicReference<Metadata>();
    String presented = "Bearer " + JWT + " " + PASSWORD_ASSIGNMENT;

    assertThatThrownBy(() -> callWith(presented, "client-correlation-0003", headers))
        .isInstanceOf(StatusRuntimeException.class);

    var rejected = line("identity authentication rejected");
    assertThat(rejected)
        .contains(
            "\"level\":\"WARN\"",
            "\"correlation_id\":\"client-correlation-0003\"",
            "\"error_code\":\"AUTHENTICATION_FAILED\"");
    assertThat(lines())
        .allSatisfy(
            line ->
                assertThat(line)
                    .doesNotContain("eyJ", "Sup3r-Secret", "synthetic-admin-token", "Bearer"));
  }

  @Test
  void aDeniedOperationIsWarnedWithAnErrorCodeAndNoIdentifiers() {
    assertThatThrownBy(() -> listUsers(PLAIN_TOKEN, "client-correlation-0004"))
        .isInstanceOf(StatusRuntimeException.class);

    assertThat(line("identity operation completed"))
        .contains(
            "\"level\":\"WARN\"",
            "\"correlation_id\":\"client-correlation-0004\"",
            "\"error_code\":\"AUTHORIZATION_DENIED\"");
    assertNoSensitiveValues();
  }

  @Test
  void everyLineAcrossTheFlowIsFreeOfTokensAndIdentifiers() {
    call(ADMIN_TOKEN, null, new AtomicReference<>());
    assertThatThrownBy(() -> listUsers(PLAIN_TOKEN, null))
        .isInstanceOf(StatusRuntimeException.class);

    assertThat(lines()).hasSizeGreaterThanOrEqualTo(6);
    assertNoSensitiveValues();
  }

  private void assertNoSensitiveValues() {
    var identities =
        List.of(fakes.accounts.get(admin).oidcIdentity(), fakes.accounts.get(plain).oidcIdentity());
    assertThat(lines())
        .allSatisfy(
            line -> {
              assertThat(line).doesNotContain(ADMIN_TOKEN, PLAIN_TOKEN, ISSUER);
              assertThat(line).doesNotContain(admin.toString(), plain.toString());
              identities.forEach(identity -> assertThat(line).doesNotContain(identity.subject()));
            });
  }

  private void call(String token, String correlation, AtomicReference<Metadata> responseHeaders) {
    callWith("Bearer " + token, correlation, responseHeaders);
  }

  private void callWith(
      String authorization, String correlation, AtomicReference<Metadata> responseHeaders) {
    var metadata = new Metadata();
    metadata.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), authorization);
    if (correlation != null) {
      metadata.put(CORRELATION, correlation);
    }
    var trailers = new AtomicReference<Metadata>();
    IdentityServiceGrpc.newBlockingStub(channel)
        .withInterceptors(
            MetadataUtils.newAttachHeadersInterceptor(metadata),
            MetadataUtils.newCaptureMetadataInterceptor(responseHeaders, trailers))
        .myAdminIdentity(MyAdminIdentityRequest.getDefaultInstance());
  }

  /** The plain account is authenticated but holds no role, so listing users is denied. */
  private void listUsers(String token, String correlation) {
    var metadata = new Metadata();
    metadata.put(
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
    if (correlation != null) {
      metadata.put(CORRELATION, correlation);
    }
    IdentityServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata))
        .institutionalUsers(InstitutionalUsersRequest.newBuilder().setFirst(10).build());
  }

  private List<String> lines() {
    return List.copyOf(appender.list).stream().map(layout::doLayout).toList();
  }

  private String line(String message) {
    return lines().stream()
        .filter(line -> line.contains("\"message\":\"" + message))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no log line for: " + message + " in " + lines()));
  }
}
