package ec.gob.sumak.config.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Timestamp;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.config.application.AgeBounds;
import ec.gob.sumak.config.application.AgeThresholdQueryService;
import ec.gob.sumak.config.application.AuthorizeConfigAccessService;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.PublishConfigurationRuleCommand;
import ec.gob.sumak.config.application.PublishConfigurationRuleService;
import ec.gob.sumak.config.application.UpdateAgeThresholdsService;
import ec.gob.sumak.config.application.port.Caller;
import ec.gob.sumak.config.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.config.application.port.ConfigurationHistory;
import ec.gob.sumak.config.application.port.ConfigurationParameterRepository;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.application.port.ConfigurationRevisionQuery;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.InstitutionalRole;
import ec.gob.sumak.config.application.port.RoleGrant;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ConfigurationRuleStatus;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.logging.LogCapture;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.ConfigServiceGrpc;
import ec.gob.sumak.contracts.config.v1.ConfigurationRequest;
import ec.gob.sumak.contracts.config.v1.ConfigurationState;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityRequest;
import ec.gob.sumak.contracts.config.v1.GetEffectiveRuleRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
import ec.gob.sumak.support.BearerTokenInterceptor;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.health.v1.HealthCheckRequest;
import io.grpc.health.v1.HealthCheckResponse;
import io.grpc.health.v1.HealthGrpc;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.MetadataUtils;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** Contract and security behaviour of the Config gRPC adapter over an in-process transport. */
class ConfigGrpcServerTest {

  private static final UUID ACTOR = new UUID(0, 9);
  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
  private static final Timestamp AS_OF =
      Timestamp.newBuilder().setSeconds(NOW.getEpochSecond()).build();

  private volatile Function<String, List<RoleGrant>> authority =
      token -> List.of(new RoleGrant(InstitutionalRole.SUPER_ADMINISTRATOR, "GLOBAL"));
  private volatile ConfigurationRevisionQuery store = (keys, asOf) -> List.of(ages());
  private WritableStore writes = new WritableStore();
  private ec.gob.sumak.config.adapter.TestTelemetry tracing;
  private ConfigGrpcServer server;
  private ManagedChannel channel;

  @BeforeEach
  void start() {
    tracing = new ec.gob.sumak.config.adapter.TestTelemetry();
    var name = InProcessServerBuilder.generateName();
    var clock = Clock.fixed(NOW, ZoneOffset.UTC);
    var configuration =
        new ConfigurationQueryService((keys, asOf) -> store.effectiveAt(keys, asOf), clock);
    var service =
        new ConfigGrpcService(
            new AuthorizeConfigAccessService(token -> new Caller(ACTOR, authority.apply(token))),
            configuration,
            new AgeThresholdQueryService(configuration, clock),
            new UpdateAgeThresholdsService(
                writes,
                writes,
                new PublishConfigurationRuleService(writes.publications, clock),
                new AgeBounds(1, 120),
                clock),
            tracing.telemetry);
    server =
        new ConfigGrpcServer(InProcessServerBuilder.forName(name), service, Duration.ofSeconds(1));
    server.start();
    channel = InProcessChannelBuilder.forName(name).build();
  }

  @AfterEach
  void stop() {
    tracing.close();
    channel.shutdownNow();
    server.stop();
  }

  @Test
  void configurationReturnsTheRevisionInForce() {
    var response = stub().configuration(ConfigurationRequest.getDefaultInstance());

    assertThat(response.getParametersList())
        .singleElement()
        .satisfies(
            parameter -> {
              assertThat(parameter.getKey()).isEqualTo("AGE_THRESHOLDS");
              assertThat(parameter.getVersion()).isEqualTo(3);
              assertThat(parameter.getValueType()).isEqualTo("INTEGER_SET");
              assertThat(parameter.getValue())
                  .isEqualTo("{\"incidentAge\":14,\"registrationAge\":16,\"voteAge\":18}");
              assertThat(parameter.getEffectiveFrom()).isEqualTo(AS_OF);
              assertThat(parameter.hasEffectiveUntil()).isFalse();
              assertThat(parameter.getState())
                  .isEqualTo(ConfigurationState.CONFIGURATION_STATE_PUBLISHED);
            });
  }

  @Test
  void ageThresholdsReturnsTheThreeAgesAndTheRuleVersion() {
    var response = stub().ageThresholds(AgeThresholdsRequest.getDefaultInstance());

    assertThat(response.getRegistrationAge()).isEqualTo(16);
    assertThat(response.getVoteAge()).isEqualTo(18);
    assertThat(response.getIncidentAge()).isEqualTo(14);
    assertThat(response.getRuleVersion()).isEqualTo(3);
  }

  @Test
  void effectiveRuleReturnsReferenceVersionAndParameters() {
    var response = stub().getEffectiveRule(rule());

    assertThat(response.getRuleRef()).isEqualTo(new UUID(0, 1).toString());
    assertThat(response.getVersion()).isEqualTo(3);
    assertThat(response.getParameters().getFieldsOrThrow("voteAge").getNumberValue()).isEqualTo(18);
    assertThat(response.hasEffectiveUntil()).isFalse();
  }

  @Test
  void effectiveRuleRejectsAValueThatWouldLosePrecision() {
    store =
        (keys, asOf) ->
            List.of(
                revision(
                    new ParameterValue.DecimalValue(new BigDecimal("0.12345678901234567890"))));

    assertFailure(
        () -> stub().getEffectiveRule(rule()),
        Status.Code.FAILED_PRECONDITION,
        "UNREPRESENTABLE_VALUE");
  }

  @Test
  void invalidRequestsAreRejected() {
    assertFailure(
        () ->
            stub()
                .getEffectiveRule(
                    GetEffectiveRuleRequest.newBuilder().setRuleCode("AGE_THRESHOLDS").build()),
        Status.Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    assertFailure(
        () -> stub().getEffectiveRule(GetEffectiveRuleRequest.newBuilder().setAsOf(AS_OF).build()),
        Status.Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    assertFailure(
        () ->
            stub()
                .ageThresholds(
                    AgeThresholdsRequest.newBuilder()
                        .setAsOf(Timestamp.newBuilder().setNanos(-1))
                        .build()),
        Status.Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
  }

  @Test
  void nothingInForceIsNotFound() {
    store = (keys, asOf) -> List.of();

    assertFailure(() -> stub().getEffectiveRule(rule()), Status.Code.NOT_FOUND, "RULE_NOT_FOUND");
    assertFailure(
        () -> stub().ageThresholds(AgeThresholdsRequest.getDefaultInstance()),
        Status.Code.NOT_FOUND,
        "AGE_THRESHOLDS_NOT_FOUND");
  }

  @Test
  void anUnusableAgeRuleIsAFailedPrecondition() {
    store = (keys, asOf) -> List.of(revision(new ParameterValue.IntegerValue(18)));

    assertFailure(
        () -> stub().ageThresholds(AgeThresholdsRequest.getDefaultInstance()),
        Status.Code.FAILED_PRECONDITION,
        "INVALID_STORED_RULE");
  }

  @Test
  void storeAndUnexpectedFailuresCarryNoDetail() {
    store =
        (keys, asOf) -> {
          throw new IllegalStateException("secret-host", new SQLException("secret-password"));
        };
    assertFailure(
        () -> stub().configuration(ConfigurationRequest.getDefaultInstance()),
        Status.Code.UNAVAILABLE,
        "STORE_UNAVAILABLE");

    store =
        (keys, asOf) -> {
          throw new UnsupportedOperationException("secret-detail");
        };
    assertFailure(
        () -> stub().configuration(ConfigurationRequest.getDefaultInstance()),
        Status.Code.INTERNAL,
        "INTERNAL");
  }

  @Test
  void writeConflictsHaveStableCodes() {
    assertThat(
            GrpcErrorMapper.toStatus(new StaleConfigurationVersionException("KEY", 1, 2))
                .getStatus()
                .getCode())
        .isEqualTo(Status.Code.ABORTED);
    assertThat(
            GrpcErrorMapper.toStatus(new IdempotencyConflictException("secret"))
                .getStatus()
                .getCode())
        .isEqualTo(Status.Code.FAILED_PRECONDITION);
  }

  @Test
  void everyOperationRequiresAToken() {
    authority =
        token -> {
          throw new AssertionError("Identity must not be asked");
        };
    var anonymous = ConfigServiceGrpc.newBlockingStub(channel);

    for (Runnable call : operations(anonymous)) {
      assertFailure(call, Status.Code.UNAUTHENTICATED, "UNAUTHENTICATED");
    }
  }

  @Test
  void everyOperationFailsClosedWithoutAnAuthorizationDecision() {
    authority =
        token -> {
          throw new CallerAuthorityUnavailableException();
        };
    store =
        (keys, asOf) -> {
          throw new AssertionError("nothing may be read");
        };

    for (Runnable call : operations(stub())) {
      assertFailure(call, Status.Code.UNAVAILABLE, "AUTHORIZATION_UNAVAILABLE");
    }
  }

  @Test
  void everyOperationDeniesACallerWithoutInstitutionalRoles() {
    authority = token -> List.of();

    for (Runnable call : operations(stub())) {
      assertFailure(call, Status.Code.PERMISSION_DENIED, "AUTHORIZATION_DENIED");
    }
  }

  @Test
  void anOtherRoleMayNotUpdate() {
    authority =
        token ->
            List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL"));

    assertFailure(
        () -> stub().updateAgeThresholds(UpdateAgeThresholdsRequest.getDefaultInstance()),
        Status.Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
  }

  @Test
  void featureAvailabilityIsUnimplementedAfterAuthorization() {
    assertFailure(
        () -> stub().featureAvailability(FeatureAvailabilityRequest.getDefaultInstance()),
        Status.Code.UNIMPLEMENTED,
        "NOT_IMPLEMENTED");
  }

  @Test
  void theSuperAdministratorPublishesAndTheAccountIsRecorded() {
    var response = stub().updateAgeThresholds(update().build());

    assertThat(response.getVersion()).isEqualTo(1);
    assertThat(response.getStatus()).isEqualTo(ConfigurationState.CONFIGURATION_STATE_PUBLISHED);
    assertThat(writes.history(AgeThresholdQueryService.RULE_CODE))
        .singleElement()
        .satisfies(revision -> assertThat(revision.approvedByRef()).isEqualTo(ACTOR));
    assertThat(stub().updateAgeThresholds(update().build())).isEqualTo(response);
  }

  @Test
  void aDeniedUpdateWritesNothing() {
    authority =
        token ->
            List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, "GLOBAL"));

    assertFailure(
        () -> stub().updateAgeThresholds(update().build()),
        Status.Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
    assertThat(writes.history(AgeThresholdQueryService.RULE_CODE)).isEmpty();
    assertThat(writes.registered).isEmpty();
  }

  @Test
  void invalidUpdatesHaveStableReasonsAndWriteNothing() {
    assertInvalid(update().clearCommandId(), "INVALID_REQUEST");
    assertInvalid(update().setCommandId("1-2-3-4-5"), "INVALID_REQUEST");
    assertInvalid(update().clearEffectiveFrom(), "INVALID_REQUEST");
    assertInvalid(update().setExpectedVersion(-1), "INVALID_REQUEST");
    assertInvalid(
        update().clearRegistrationAge().clearVoteAge().clearIncidentAge(), "INVALID_REQUEST");
    assertInvalid(update().clearVoteAge(), "INCOMPLETE_FIRST_PUBLICATION");
    assertInvalid(update().setVoteAge(121), "AGE_OUT_OF_BOUNDS");
    assertInvalid(update().setIncidentAge(0), "AGE_OUT_OF_BOUNDS");
    assertInvalid(
        update().setEffectiveFrom(AS_OF.toBuilder().setSeconds(AS_OF.getSeconds() - 1)),
        "EFFECTIVE_FROM_IN_PAST");
    assertFailure(
        () -> stub().updateAgeThresholds(update().setExpectedVersion(4).build()),
        Status.Code.ABORTED,
        "VERSION_CONFLICT");
    assertThat(writes.history(AgeThresholdQueryService.RULE_CODE)).isEmpty();
    assertThat(writes.registered).isEmpty();
  }

  private void assertInvalid(UpdateAgeThresholdsRequest.Builder request, String reason) {
    assertFailure(
        () -> stub().updateAgeThresholds(request.build()), Status.Code.INVALID_ARGUMENT, reason);
  }

  private static UpdateAgeThresholdsRequest.Builder update() {
    return UpdateAgeThresholdsRequest.newBuilder()
        .setRegistrationAge(16)
        .setVoteAge(18)
        .setIncidentAge(14)
        .setEffectiveFrom(AS_OF)
        .setCommandId(new UUID(0, 5).toString());
  }

  @Test
  void noDataIsReadAfterTheDeadlineExpires() throws InterruptedException {
    var read = new java.util.concurrent.atomic.AtomicBoolean();
    var released = new java.util.concurrent.CountDownLatch(1);
    authority =
        token -> {
          // Holds the authorization decision until the call deadline cancels the context.
          while (!io.grpc.Context.current().isCancelled()) {
            Thread.onSpinWait();
          }
          released.countDown();
          return List.of(new RoleGrant(InstitutionalRole.SUPER_ADMINISTRATOR, "GLOBAL"));
        };
    store =
        (keys, asOf) -> {
          read.set(true);
          return List.of();
        };

    assertThatThrownBy(
            () ->
                stub()
                    .withDeadlineAfter(200, TimeUnit.MILLISECONDS)
                    .configuration(ConfigurationRequest.getDefaultInstance()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.DEADLINE_EXCEEDED));
    assertThat(released.await(5, TimeUnit.SECONDS)).isTrue();
    server.stop();
    assertThat(read).isFalse();
  }

  @Test
  void healthReportsTheServiceAsServing() {
    var health =
        HealthGrpc.newBlockingStub(channel)
            .check(
                HealthCheckRequest.newBuilder().setService(ConfigServiceGrpc.SERVICE_NAME).build());

    assertThat(health.getStatus()).isEqualTo(HealthCheckResponse.ServingStatus.SERVING);
  }

  private static List<Runnable> operations(ConfigServiceGrpc.ConfigServiceBlockingStub stub) {
    return List.of(
        () -> stub.configuration(ConfigurationRequest.getDefaultInstance()),
        () -> stub.ageThresholds(AgeThresholdsRequest.getDefaultInstance()),
        () -> stub.updateAgeThresholds(UpdateAgeThresholdsRequest.getDefaultInstance()),
        () -> stub.featureAvailability(FeatureAvailabilityRequest.getDefaultInstance()),
        () -> stub.getEffectiveRule(rule()));
  }

  @Test
  void callCreatesAServerSpanWithTheRemoteParentAndLogsTraceIds() {
    var trace = "0af7651916cd43dd8448eb211c80319c";
    var headers = new Metadata();
    headers.put(BearerTokenInterceptor.AUTHORIZATION, "Bearer synthetic-token-secret");
    headers.put(
        Metadata.Key.of("traceparent", Metadata.ASCII_STRING_MARSHALLER),
        "00-" + trace + "-b7ad6b7169203331-01");
    try (var capture = new LogCapture()) {
      ConfigServiceGrpc.newBlockingStub(channel)
          .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
          .configuration(ConfigurationRequest.getDefaultInstance());

      var span = tracing.exporter.getFinishedSpanItems().getFirst();
      assertThat(span.getName()).isEqualTo("sumak.config.v1.ConfigService/configuration");
      assertThat(span.getKind()).isEqualTo(io.opentelemetry.api.trace.SpanKind.SERVER);
      assertThat(span.getTraceId()).isEqualTo(trace);
      assertThat(span.getParentSpanId()).isEqualTo("b7ad6b7169203331");
      assertThat(span.getAttributes().toString())
          .contains("rpc.method")
          .doesNotContain("synthetic-token-secret")
          .doesNotContain("Bearer");
      assertThat(capture.output())
          .contains("\"trace_id\":\"" + trace + "\"")
          .contains("\"span_id\":\"" + span.getSpanId() + "\"");
    }
    assertThat(MDC.get("trace_id")).isNull();
  }

  @Test
  void rejectedCallStillEndsItsSpanWithTheGrpcStatusCode() {
    authority = token -> List.of();
    assertFailure(
        () -> stub().configuration(ConfigurationRequest.getDefaultInstance()),
        Status.Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
    var span = tracing.exporter.getFinishedSpanItems().getFirst();
    assertThat(span.getAttributes().toString()).contains("rpc.grpc.status_code");
  }

  private ConfigServiceGrpc.ConfigServiceBlockingStub stub() {
    var headers = new Metadata();
    headers.put(BearerTokenInterceptor.AUTHORIZATION, "Bearer synthetic-token");
    return ConfigServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private static GetEffectiveRuleRequest rule() {
    return GetEffectiveRuleRequest.newBuilder()
        .setRuleCode("AGE_THRESHOLDS")
        .setAsOf(AS_OF)
        .build();
  }

  private static ConfigurationRuleRevision ages() {
    return revision(
        new ParameterValue.IntegerSetValue(
            Map.of("registrationAge", 16L, "voteAge", 18L, "incidentAge", 14L)));
  }

  private static ConfigurationRuleRevision revision(ParameterValue value) {
    return new ConfigurationRuleRevision(
        new UUID(0, 1),
        "AGE_THRESHOLDS",
        3,
        value,
        ConfigurationRuleStatus.PUBLISHED,
        NOW,
        null,
        new UUID(0, 2),
        NOW);
  }

  private static void assertFailure(Runnable call, Status.Code code, String reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(code);
              assertThat(failure.getStatus().getDescription()).isEqualTo(reason);
              var details = StatusProto.fromThrowable(failure).getDetailsList();
              assertThat(details)
                  .singleElement()
                  .satisfies(
                      detail -> {
                        var info = detail.unpack(ErrorInfo.class);
                        assertThat(info.getReason()).isEqualTo(reason);
                        assertThat(info.getDomain()).isEqualTo("config.sumak");
                        assertThat(info.getMetadataMap()).isEmpty();
                      });
              assertThat(failure.toString()).doesNotContain("secret");
            });
  }

  /** In-memory writes behind the update use case. */
  private static final class WritableStore
      implements ConfigurationParameterRepository, ConfigurationHistory {
    final InMemoryStore publications = new InMemoryStore();
    final Map<String, ConfigurationParameter> registered = new HashMap<>();

    @Override
    public void register(ConfigurationParameter parameter) {
      registered.put(parameter.key(), parameter);
    }

    @Override
    public Optional<ConfigurationParameter> findByKey(String key) {
      return Optional.ofNullable(registered.get(key));
    }

    @Override
    public List<ConfigurationRuleRevision> history(String ruleKey) {
      return publications.results.values().stream().toList();
    }

    @Override
    public Optional<ConfigurationRuleRevision> replay(PublishConfigurationRuleCommand command) {
      return Optional.ofNullable(publications.results.get(command.commandId()));
    }
  }

  private static final class InMemoryStore implements ConfigurationPublicationStore {
    final Map<UUID, ConfigurationRuleRevision> results = new LinkedHashMap<>();

    @Override
    public ConfigurationRuleRevision publish(
        PublishConfigurationRuleCommand command, Instant publishedAt) {
      var revision =
          new ConfigurationRuleRevision(
              command.revisionId(),
              command.ruleKey(),
              command.expectedVersion() + 1,
              command.value(),
              ConfigurationRuleStatus.PUBLISHED,
              command.effectiveFrom(),
              null,
              command.actorRef(),
              publishedAt);
      results.put(command.commandId(), revision);
      return revision;
    }
  }

  // Structured logging (SCRUM-186)

  private static final String SYNTHETIC_JWT =
      "eyJhbGciOi" + "JIUzI1NiJ9.eyJzdWIiOiJzeW50aGV0aWMifQ.c2lnbmF0dXJlLXN5bnRoZXRpYw";

  private ConfigServiceGrpc.ConfigServiceBlockingStub stubWith(String token, String correlationId) {
    var headers = new Metadata();
    headers.put(BearerTokenInterceptor.AUTHORIZATION, "Bearer " + token);
    if (correlationId != null) {
      headers.put(BearerTokenInterceptor.CORRELATION, correlationId);
    }
    return ConfigServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  @Test
  void completedCallLogsStandardFieldsWithTheInboundCorrelationIdAndNoToken() {
    try (var capture = new LogCapture()) {
      stubWith(SYNTHETIC_JWT, "corr-inbound-0001")
          .ageThresholds(AgeThresholdsRequest.getDefaultInstance());

      var info =
          capture.lines().stream()
              .filter(line -> line.contains("\"level\":\"INFO\""))
              .findFirst()
              .orElseThrow();
      assertThat(info)
          .contains("\"service\":\"config-svc\"")
          .contains("\"correlation_id\":\"corr-inbound-0001\"")
          .contains("\"operation\":\"age_thresholds\"")
          .contains("\"duration_ms\":")
          .doesNotContain("error_code");
      assertThat(capture.output()).doesNotContain(SYNTHETIC_JWT).doesNotContain("Bearer");
    }
    assertThat(MDC.get("correlation_id")).isNull();
  }

  @Test
  void callWithoutCorrelationIdGetsAGeneratedOneAndMalformedIsReplaced() {
    try (var capture = new LogCapture()) {
      stubWith("synthetic-token", null).configuration(ConfigurationRequest.getDefaultInstance());
      stubWith("synthetic-token", "bad id!")
          .configuration(ConfigurationRequest.getDefaultInstance());

      assertThat(capture.output())
          .containsPattern("\"correlation_id\":\"[0-9a-f-]{36}\"")
          .doesNotContain("bad id!");
    }
  }

  @Test
  void deniedCallWarnsWithErrorCodeAndWritesNoSensitiveData() {
    authority = token -> List.of();
    try (var capture = new LogCapture()) {
      assertFailure(
          () ->
              stubWith(SYNTHETIC_JWT, "corr-denied-0001")
                  .updateAgeThresholds(UpdateAgeThresholdsRequest.getDefaultInstance()),
          Status.Code.PERMISSION_DENIED,
          "AUTHORIZATION_DENIED");

      var output = capture.output();
      assertThat(output)
          .contains("\"level\":\"WARN\"")
          .contains("\"error_code\":\"PERMISSION_DENIED\"")
          .contains("\"operation\":\"update_age_thresholds\"")
          .doesNotContain(SYNTHETIC_JWT);
    }
  }

  @Test
  void unexpectedFailureLogsErrorWithCodeAndNoExceptionMessage() {
    store =
        (keys, asOf) -> {
          throw new UnsupportedOperationException("password" + "=SyntheticPass1");
        };
    try (var capture = new LogCapture()) {
      assertFailure(
          () -> stub().configuration(ConfigurationRequest.getDefaultInstance()),
          Status.Code.INTERNAL,
          "INTERNAL");

      assertThat(capture.output())
          .contains("\"level\":\"ERROR\"")
          .contains("\"error_code\":\"INTERNAL\"")
          .doesNotContain("SyntheticPass1");
    }
  }

  @Test
  void updateWritesStartAndEndInfoLogs() {
    try (var capture = new LogCapture()) {
      stub().updateAgeThresholds(update().build());

      assertThat(capture.lines().stream().filter(l -> l.contains("update_age_thresholds")))
          .anyMatch(l -> l.contains("\"level\":\"INFO\"") && l.contains("started"))
          .anyMatch(l -> l.contains("\"level\":\"INFO\"") && l.contains("duration_ms"));
    }
  }
}
