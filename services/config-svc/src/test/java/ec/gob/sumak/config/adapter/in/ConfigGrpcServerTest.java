package ec.gob.sumak.config.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Timestamp;
import com.google.rpc.ErrorInfo;
import ec.gob.sumak.config.application.AgeThresholdQueryService;
import ec.gob.sumak.config.application.AuthorizeConfigAccessService;
import ec.gob.sumak.config.application.ConfigurationQueryService;
import ec.gob.sumak.config.application.port.CallerAuthority;
import ec.gob.sumak.config.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.config.application.port.ConfigurationRevisionQuery;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.InstitutionalRole;
import ec.gob.sumak.config.application.port.RoleGrant;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ConfigurationRuleStatus;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.contracts.config.v1.AgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.ConfigServiceGrpc;
import ec.gob.sumak.contracts.config.v1.ConfigurationRequest;
import ec.gob.sumak.contracts.config.v1.ConfigurationState;
import ec.gob.sumak.contracts.config.v1.FeatureAvailabilityRequest;
import ec.gob.sumak.contracts.config.v1.GetEffectiveRuleRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Contract and security behaviour of the Config gRPC adapter over an in-process transport. */
class ConfigGrpcServerTest {

  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
  private static final Timestamp AS_OF =
      Timestamp.newBuilder().setSeconds(NOW.getEpochSecond()).build();

  private volatile CallerAuthority authority =
      token -> List.of(new RoleGrant(InstitutionalRole.SUPER_ADMINISTRATOR, "GLOBAL"));
  private volatile ConfigurationRevisionQuery store = (keys, asOf) -> List.of(ages());
  private ConfigGrpcServer server;
  private ManagedChannel channel;

  @BeforeEach
  void start() {
    var name = InProcessServerBuilder.generateName();
    var clock = Clock.fixed(NOW, ZoneOffset.UTC);
    var configuration =
        new ConfigurationQueryService((keys, asOf) -> store.effectiveAt(keys, asOf), clock);
    var service =
        new ConfigGrpcService(
            new AuthorizeConfigAccessService(token -> authority.activeRoles(token)),
            configuration,
            new AgeThresholdQueryService(configuration, clock));
    server =
        new ConfigGrpcServer(InProcessServerBuilder.forName(name), service, Duration.ofSeconds(1));
    server.start();
    channel = InProcessChannelBuilder.forName(name).build();
  }

  @AfterEach
  void stop() {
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
  void operationsWithoutAUseCaseAreUnimplementedAfterAuthorization() {
    assertFailure(
        () -> stub().updateAgeThresholds(UpdateAgeThresholdsRequest.getDefaultInstance()),
        Status.Code.UNIMPLEMENTED,
        "NOT_IMPLEMENTED");
    assertFailure(
        () -> stub().featureAvailability(FeatureAvailabilityRequest.getDefaultInstance()),
        Status.Code.UNIMPLEMENTED,
        "NOT_IMPLEMENTED");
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
}
