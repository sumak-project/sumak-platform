package ec.gob.sumak.citizen.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Descriptors.FieldDescriptor;
import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.adapter.TestTelemetry;
import ec.gob.sumak.citizen.application.IdempotencyConflictException;
import ec.gob.sumak.citizen.application.ProfileQueryService;
import ec.gob.sumak.citizen.application.ProfileSuspendedException;
import ec.gob.sumak.citizen.application.UpdateMyConsentUseCase;
import ec.gob.sumak.citizen.application.UpdateMyProfileUseCase;
import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.application.port.StaleProfileException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import ec.gob.sumak.citizen.logging.LogCapture;
import ec.gob.sumak.contracts.citizen.v1.CitizenProfileServiceGrpc;
import ec.gob.sumak.contracts.citizen.v1.MyProfileRequest;
import ec.gob.sumak.contracts.citizen.v1.MyProfileResponse;
import ec.gob.sumak.contracts.citizen.v1.UpdateMyConsentRequest;
import ec.gob.sumak.contracts.citizen.v1.UpdateMyProfileRequest;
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
import io.opentelemetry.api.trace.SpanKind;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CitizenGrpcServiceTest {
  private static final String TOKEN = "synthetic-service-token";

  private final UUID account = UUID.randomUUID();
  private final CitizenProfile profile =
      CitizenProfile.register(
          UUID.randomUUID(),
          account,
          ProfileStatus.PENDING,
          1,
          Instant.parse("2026-12-06T10:00:00Z"));
  private boolean storeDown;
  private RuntimeException updateFailure;
  private UpdateMyProfileUseCase.Command lastCommand;
  private RuntimeException consentFailure;
  private UpdateMyConsentUseCase.Command lastConsent;
  private final UUID consentRef = UUID.randomUUID();
  private Server server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() throws Exception {
    otel = new TestTelemetry();
    CitizenProfileStore store =
        new CitizenProfileStore() {
          @Override
          public Optional<CitizenProfile> findByAccountRef(UUID accountRef) {
            if (storeDown) {
              throw new ProfileStoreException("down", new RuntimeException());
            }
            return accountRef.equals(account) ? Optional.of(profile) : Optional.empty();
          }

          @Override
          public Optional<CitizenProfile> lockByAccountRef(UUID accountRef) {
            throw new UnsupportedOperationException();
          }

          @Override
          public void insert(CitizenProfile p) {
            throw new UnsupportedOperationException();
          }

          @Override
          public void update(CitizenProfile next, long expected) {
            throw new UnsupportedOperationException();
          }
        };
    var queries =
        new ProfileQueryService(
            store,
            new ec.gob.sumak.resilience.Policy() {
              @Override
              public <T> T execute(java.util.function.Supplier<T> operation) {
                return operation.get();
              }
            });
    UpdateMyProfileUseCase updates =
        command -> {
          lastCommand = command;
          if (updateFailure != null) {
            throw updateFailure;
          }
          return new UpdateMyProfileUseCase.Result(2, true);
        };
    var service =
        new CitizenGrpcService(
            queries,
            updates,
            consent -> {
              lastConsent = consent;
              if (consentFailure != null) {
                throw consentFailure;
              }
              return new UpdateMyConsentUseCase.Result(consentRef, 3, true);
            },
            otel.telemetry);
    String name = "citizen-" + UUID.randomUUID();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(service, new ServiceCredentialInterceptor(TOKEN)))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(name).directExecutor().build();
  }

  @AfterEach
  void stop() {
    channel.shutdownNow();
    server.shutdownNow();
    otel.close();
  }

  private CitizenProfileServiceGrpc.CitizenProfileServiceBlockingStub stub(String token) {
    var stub = CitizenProfileServiceGrpc.newBlockingStub(channel);
    return token == null ? stub : stub.withCallCredentials(bearer(token));
  }

  private static CallCredentials bearer(String token) {
    return new CallCredentials() {
      @Override
      public void applyRequestMetadata(
          RequestInfo requestInfo, Executor appExecutor, MetadataApplier applier) {
        var headers = new Metadata();
        headers.put(ServiceCredentialInterceptor.AUTHORIZATION, "Bearer " + token);
        applier.apply(headers);
      }
    };
  }

  private static MyProfileRequest request(UUID account) {
    return MyProfileRequest.newBuilder().setAccountRef(account.toString()).build();
  }

  @Test
  void returnsTheMinimalProfileForAnExistingAccount() {
    MyProfileResponse response = stub(TOKEN).myProfile(request(account));

    assertThat(response.getProfileRef()).isEqualTo(profile.id().toString());
    assertThat(response.getAccountRef()).isEqualTo(account.toString());
    assertThat(response.getStatus()).isEqualTo("PENDING");
    assertThat(response.getLanguage()).isEqualTo("es");
    assertThat(response.getVersion()).isEqualTo(1);
  }

  @Test
  void responseContractHasNoCedulaContactOrBirthDateField() {
    var fields =
        MyProfileResponse.getDescriptor().getFields().stream()
            .map(FieldDescriptor::getName)
            .toList();
    assertThat(fields)
        .containsExactlyInAnyOrder(
            "profile_ref", "account_ref", "status", "language", "version", "parish_ref");
  }

  @Test
  void unknownReferenceIsNotFoundWithAFixedReason() {
    assertThatThrownBy(() -> stub(TOKEN).myProfile(request(UUID.randomUUID())))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND);
              assertThat(StatusProto.fromThrowable(failure).getMessage())
                  .isEqualTo("PROFILE_NOT_FOUND");
            });
  }

  @Test
  void malformedReferenceIsInvalidArgument() {
    assertThatThrownBy(
            () ->
                stub(TOKEN)
                    .myProfile(MyProfileRequest.newBuilder().setAccountRef("not-a-uuid").build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
  }

  @Test
  void storeOutageIsUnavailable() {
    storeDown = true;
    assertThatThrownBy(() -> stub(TOKEN).myProfile(request(account)))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
  }

  @Test
  void callWithoutServiceCredentialIsRejected() {
    try (var logs = new LogCapture()) {
      assertThatThrownBy(() -> stub(null).myProfile(request(account)))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              failure ->
                  assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
      assertThat(logs.output()).contains("\"level\":\"WARN\"").contains("UNAUTHENTICATED");
    }
  }

  @Test
  void callWithWrongServiceCredentialIsRejected() {
    assertThatThrownBy(() -> stub("wrong").myProfile(request(account)))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure ->
                assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
  }

  @Test
  void serverWithoutConfiguredCredentialRefusesEveryCall() throws Exception {
    String name = "closed-" + UUID.randomUUID();
    var closed =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(
                ServerInterceptors.intercept(
                    new CitizenGrpcService(
                        new ProfileQueryService(null, null), null, null, CitizenTelemetry.noop()),
                    new ServiceCredentialInterceptor("")))
            .build()
            .start();
    var closedChannel = InProcessChannelBuilder.forName(name).directExecutor().build();
    try {
      var stub =
          CitizenProfileServiceGrpc.newBlockingStub(closedChannel).withCallCredentials(bearer(""));
      assertThatThrownBy(() -> stub.myProfile(request(account)))
          .isInstanceOfSatisfying(
              StatusRuntimeException.class,
              failure ->
                  assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
    } finally {
      closedChannel.shutdownNow();
      closed.shutdownNow();
    }
  }

  @Test
  void serverSpanIsRecordedWithoutTheAccountReference() {
    stub(TOKEN).myProfile(request(account));

    var spans = otel.exporter.getFinishedSpanItems();
    assertThat(spans).hasSize(1);
    var span = spans.get(0);
    assertThat(span.getKind()).isEqualTo(SpanKind.SERVER);
    assertThat(span.getName()).isEqualTo("sumak.citizen.v1.CitizenProfileService/MyProfile");
    assertThat(span.getAttributes().toString()).doesNotContain(account.toString());
  }

  @Test
  void callsLogAtInfoAndNeverTheAccountReference() {
    try (var logs = new LogCapture()) {
      stub(TOKEN).myProfile(request(account));
      assertThat(logs.output()).contains("\"level\":\"INFO\"").contains("my_profile");
      assertThat(logs.output()).doesNotContain(account.toString());
    }
  }

  private UpdateMyProfileRequest.Builder update() {
    return UpdateMyProfileRequest.newBuilder()
        .setAccountRef(account.toString())
        .setCommandId(UUID.randomUUID().toString())
        .setExpectedVersion(1);
  }

  private void assertUpdateRejected(RuntimeException failure, Status.Code code, String reason) {
    updateFailure = failure;
    assertThatThrownBy(() -> stub(TOKEN).updateMyProfile(update().setLanguage("en").build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            error -> {
              assertThat(error.getStatus().getCode()).isEqualTo(code);
              assertThat(StatusProto.fromThrowable(error).getMessage()).isEqualTo(reason);
            });
  }

  @Test
  void updateMyProfileMapsTheRequestAndAnswersVersionAndChanged() {
    var parish = UUID.randomUUID();
    var response =
        stub(TOKEN)
            .updateMyProfile(update().setParishRef(parish.toString()).setLanguage("qu").build());

    assertThat(response.getVersion()).isEqualTo(2);
    assertThat(response.getChanged()).isTrue();
    assertThat(lastCommand.accountRef()).isEqualTo(account);
    assertThat(lastCommand.expectedVersion()).isEqualTo(1);
    assertThat(lastCommand.parishRef()).isEqualTo(parish);
    assertThat(lastCommand.language()).isEqualTo("qu");
  }

  @Test
  void updateMyProfileTreatsEmptyOptionalFieldsAsKeep() {
    stub(TOKEN).updateMyProfile(update().build());

    assertThat(lastCommand.parishRef()).isNull();
    assertThat(lastCommand.language()).isNull();
  }

  @Test
  void updateMyProfileMapsDomainFailuresToFixedStatusAndReason() {
    assertUpdateRejected(new StaleProfileException(), Status.Code.ABORTED, "VERSION_CONFLICT");
    assertUpdateRejected(
        new IdempotencyConflictException(),
        Status.Code.FAILED_PRECONDITION,
        "IDEMPOTENCY_CONFLICT");
    assertUpdateRejected(
        new ProfileSuspendedException(), Status.Code.FAILED_PRECONDITION, "PROFILE_SUSPENDED");
    assertUpdateRejected(
        new ec.gob.sumak.citizen.application.ProfileNotFoundException(),
        Status.Code.NOT_FOUND,
        "PROFILE_NOT_FOUND");
    assertUpdateRejected(
        new IllegalArgumentException("language is not supported"),
        Status.Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    assertUpdateRejected(new IllegalStateException("boom"), Status.Code.INTERNAL, "INTERNAL");
  }

  @Test
  void updateMyProfileRejectsMalformedIdentifiers() {
    assertThatThrownBy(() -> stub(TOKEN).updateMyProfile(update().setCommandId("nope").build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            error ->
                assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    assertThatThrownBy(() -> stub(TOKEN).updateMyProfile(update().setParishRef("nope").build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            error ->
                assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
  }

  @Test
  void updateMyProfileLogsAndSpansNeverCarryParishLanguageOrReferences() {
    var parish = UUID.randomUUID();
    try (var logs = new LogCapture()) {
      stub(TOKEN)
          .updateMyProfile(update().setParishRef(parish.toString()).setLanguage("qu").build());
      updateFailure = new StaleProfileException();
      assertThatThrownBy(
              () ->
                  stub(TOKEN)
                      .updateMyProfile(
                          update().setParishRef(parish.toString()).setLanguage("qu").build()))
          .isInstanceOf(StatusRuntimeException.class);

      assertThat(logs.output()).contains("update_my_profile").contains("\"level\":\"INFO\"");
      assertThat(logs.output())
          .contains("\"level\":\"WARN\"")
          .doesNotContain(parish.toString())
          .doesNotContain(account.toString())
          .doesNotContain("\"qu\"");
    }
    var spans = otel.exporter.getFinishedSpanItems();
    assertThat(spans).hasSize(2);
    for (var span : spans) {
      assertThat(span.getName())
          .isEqualTo("sumak.citizen.v1.CitizenProfileService/UpdateMyProfile");
      assertThat(span.getAttributes().toString())
          .doesNotContain(parish.toString())
          .doesNotContain(account.toString())
          .doesNotContain("qu");
    }
  }

  private UpdateMyConsentRequest.Builder consent() {
    return UpdateMyConsentRequest.newBuilder()
        .setAccountRef(account.toString())
        .setCommandId(UUID.randomUUID().toString())
        .setPurpose("NOTIFICATIONS")
        .setGranted(true)
        .setPolicyVersion("v1")
        .setChannel("MOBILE");
  }

  private void assertConsentRejected(RuntimeException failure, Status.Code code, String reason) {
    consentFailure = failure;
    assertThatThrownBy(() -> stub(TOKEN).updateMyConsent(consent().build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            error -> {
              assertThat(error.getStatus().getCode()).isEqualTo(code);
              assertThat(StatusProto.fromThrowable(error).getMessage()).isEqualTo(reason);
            });
  }

  @Test
  void updateMyConsentMapsTheRequestAndAnswersRefVersionAndChanged() {
    var commandId = UUID.randomUUID();
    var response =
        stub(TOKEN)
            .updateMyConsent(
                consent().setCommandId(commandId.toString()).setGranted(false).build());

    assertThat(response.getConsentRef()).isEqualTo(consentRef.toString());
    assertThat(response.getVersion()).isEqualTo(3);
    assertThat(response.getChanged()).isTrue();
    assertThat(lastConsent.accountRef()).isEqualTo(account);
    assertThat(lastConsent.commandId()).isEqualTo(commandId);
    assertThat(lastConsent.purpose()).isEqualTo("NOTIFICATIONS");
    assertThat(lastConsent.granted()).isFalse();
    assertThat(lastConsent.policyVersion()).isEqualTo("v1");
    assertThat(lastConsent.channel()).isEqualTo("MOBILE");
  }

  @Test
  void updateMyConsentMapsDomainFailuresToFixedStatusAndReason() {
    assertConsentRejected(
        new IdempotencyConflictException(),
        Status.Code.FAILED_PRECONDITION,
        "IDEMPOTENCY_CONFLICT");
    assertConsentRejected(
        new ec.gob.sumak.citizen.application.ProfileNotFoundException(),
        Status.Code.NOT_FOUND,
        "PROFILE_NOT_FOUND");
    assertConsentRejected(
        new IllegalArgumentException("purpose must be a short code"),
        Status.Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    assertConsentRejected(new IllegalStateException("boom"), Status.Code.INTERNAL, "INTERNAL");
  }

  @Test
  void updateMyConsentRejectsMalformedIdentifiers() {
    assertThatThrownBy(() -> stub(TOKEN).updateMyConsent(consent().setCommandId("nope").build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            error ->
                assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    assertThatThrownBy(() -> stub(TOKEN).updateMyConsent(consent().setAccountRef("x").build()))
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            error ->
                assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
  }

  @Test
  void updateMyConsentLogsAndSpansNeverCarryPurposeOrReferences() {
    try (var logs = new LogCapture()) {
      stub(TOKEN).updateMyConsent(consent().build());
      consentFailure = new IdempotencyConflictException();
      assertThatThrownBy(() -> stub(TOKEN).updateMyConsent(consent().build()))
          .isInstanceOf(StatusRuntimeException.class);

      assertThat(logs.output())
          .contains("update_my_consent")
          .contains("\"level\":\"INFO\"")
          .contains("\"level\":\"WARN\"")
          .doesNotContain("NOTIFICATIONS")
          .doesNotContain(account.toString())
          .doesNotContain(consentRef.toString());
    }
    var spans = otel.exporter.getFinishedSpanItems();
    assertThat(spans).hasSize(2);
    for (var span : spans) {
      assertThat(span.getName())
          .isEqualTo("sumak.citizen.v1.CitizenProfileService/UpdateMyConsent");
      assertThat(span.getAttributes().toString())
          .doesNotContain("NOTIFICATIONS")
          .doesNotContain(account.toString());
    }
  }
}
