package ec.gob.sumak.citizen.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.protobuf.Descriptors.FieldDescriptor;
import ec.gob.sumak.citizen.adapter.CitizenTelemetry;
import ec.gob.sumak.citizen.adapter.TestTelemetry;
import ec.gob.sumak.citizen.application.ProfileQueryService;
import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import ec.gob.sumak.citizen.logging.LogCapture;
import ec.gob.sumak.contracts.citizen.v1.CitizenProfileServiceGrpc;
import ec.gob.sumak.contracts.citizen.v1.MyProfileRequest;
import ec.gob.sumak.contracts.citizen.v1.MyProfileResponse;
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
    var service = new CitizenGrpcService(queries, otel.telemetry);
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
        .containsExactlyInAnyOrder("profile_ref", "account_ref", "status", "language", "version");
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
                        new ProfileQueryService(null, null), CitizenTelemetry.noop()),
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
}
