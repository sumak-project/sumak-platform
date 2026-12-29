package ec.gob.sumak.media.adapter.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.rpc.ErrorInfo;
import ec.gob.sumak.contracts.media.v1.CompleteMediaValidationRequest;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadRequest;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentRequest;
import ec.gob.sumak.contracts.media.v1.MediaServiceGrpc;
import ec.gob.sumak.contracts.media.v1.RefreshUploadIntentRequest;
import ec.gob.sumak.media.adapter.TestTelemetry;
import ec.gob.sumak.media.application.AuthorizeMediaAccessService;
import ec.gob.sumak.media.application.CompleteMediaValidationService;
import ec.gob.sumak.media.application.ConfirmMediaUploadService;
import ec.gob.sumak.media.application.CreateUploadIntentService;
import ec.gob.sumak.media.application.RefreshUploadIntentService;
import ec.gob.sumak.media.application.UploadPolicy;
import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.CallerAuthority;
import ec.gob.sumak.media.application.port.CallerAuthorityUnavailableException;
import ec.gob.sumak.media.application.port.CallerRejectedException;
import ec.gob.sumak.media.application.port.EventOutbox;
import ec.gob.sumak.media.application.port.InstitutionalRole;
import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.application.port.RoleGrant;
import ec.gob.sumak.media.application.port.StorageGateway;
import ec.gob.sumak.media.application.port.StorageUnavailableException;
import ec.gob.sumak.media.application.port.UnitOfWork;
import ec.gob.sumak.support.BearerTokenInterceptor;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The gRPC contract of the media write model, including its security refusals. */
class MediaGrpcServiceTest {
  private static final String SHA = "a".repeat(64);
  private final Memory store = new Memory();
  private final UUID account = UUID.randomUUID();
  private final List<MediaEvent> events = new ArrayList<>();
  private RuntimeException authorityFailure;
  private boolean storageDown;
  private Optional<StorageGateway.StoredObject> stored = Optional.empty();
  private Server server;
  private ManagedChannel channel;
  private TestTelemetry otel;

  @BeforeEach
  void start() throws Exception {
    otel = new TestTelemetry();
    CallerAuthority authority =
        token -> {
          if (authorityFailure != null) {
            throw authorityFailure;
          }
          var role =
              switch (token) {
                case "incident" -> InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR;
                case "citizen" -> InstitutionalRole.CITIZEN;
                case "processor" -> InstitutionalRole.SUPER_ADMINISTRATOR;
                default -> InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
              };
          return new Caller(account, List.of(new RoleGrant(role, "GLOBAL")));
        };
    StorageGateway storage =
        new StorageGateway() {
          @Override
          public UploadTarget issueUploadTarget(UploadSpec spec) {
            if (storageDown) {
              throw new StorageUnavailableException();
            }
            return new UploadTarget(
                "opaque-target-value", java.util.Map.of("content-type", "image/jpeg"));
          }

          @Override
          public Optional<StoredObject> inspect(String bucketClass, String objectKey) {
            return stored;
          }

          @Override
          public DownloadTarget issueDownloadTarget(
              String bucketClass, String objectKey, java.time.Instant expiresAt) {
            throw new UnsupportedOperationException();
          }

          @Override
          public void abort(String bucketClass, String objectKey) {}
        };
    UnitOfWork direct =
        new UnitOfWork() {
          @Override
          public <T> T execute(Supplier<T> work) {
            return work.get();
          }
        };
    EventOutbox outbox = events::add;
    var service =
        new MediaGrpcService(
            new AuthorizeMediaAccessService(authority),
            new CreateUploadIntentService(
                store,
                store,
                storage,
                direct,
                Clock.systemUTC(),
                UploadPolicy.parse("INCIDENT:image/jpeg=5242880"),
                Duration.ofSeconds(300)),
            new ConfirmMediaUploadService(
                store, store, storage, outbox, direct, Clock.systemUTC(), UUID::randomUUID),
            new RefreshUploadIntentService(
                store, storage, direct, Clock.systemUTC(), Duration.ofSeconds(300)),
            new CompleteMediaValidationService(
                store, store, outbox, direct, Clock.systemUTC(), UUID::randomUUID),
            otel.telemetry);
    var name = "media-" + UUID.randomUUID();
    server =
        InProcessServerBuilder.forName(name)
            .directExecutor()
            .addService(ServerInterceptors.intercept(service, new BearerTokenInterceptor()))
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

  private MediaServiceGrpc.MediaServiceBlockingStub stub(String token) {
    var headers = new Metadata();
    if (token != null) {
      headers.put(BearerTokenInterceptor.AUTHORIZATION, "Bearer " + token);
    }
    return MediaServiceGrpc.newBlockingStub(channel)
        .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
  }

  private static CreateUploadIntentRequest create(String kind, long size) {
    return CreateUploadIntentRequest.newBuilder()
        .setResourceKind(kind)
        .setContentType("image/jpeg")
        .setSizeBytes(size)
        .setSha256(SHA)
        .setCommandId(UUID.randomUUID().toString())
        .build();
  }

  private static void refused(Runnable call, Code code, String reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            StatusRuntimeException.class,
            failure -> {
              assertThat(failure.getStatus().getCode()).isEqualTo(code);
              try {
                var info = StatusProto.fromThrowable(failure).getDetails(0);
                assertThat(info.unpack(ErrorInfo.class).getReason()).isEqualTo(reason);
                assertThat(info.unpack(ErrorInfo.class).getDomain()).isEqualTo("media.sumak");
              } catch (com.google.protobuf.InvalidProtocolBufferException broken) {
                throw new AssertionError(broken);
              }
            });
  }

  @Test
  void createsAnIntentAndConfirmsTheUpload() {
    var intent = stub("incident").createUploadIntent(create("INCIDENT", 1024));
    assertThat(intent.getUploadTarget()).isEqualTo("opaque-target-value");
    assertThat(intent.getExpiresAt().getSeconds()).isPositive();
    assertThat(intent.getHeadersMap()).containsEntry("content-type", "image/jpeg");

    stored = Optional.of(new StorageGateway.StoredObject(1024, SHA, "image/jpeg", "v1"));
    var confirmed =
        stub("incident")
            .confirmMediaUpload(
                ConfirmMediaUploadRequest.newBuilder()
                    .setIntentId(intent.getIntentId())
                    .setSha256(SHA)
                    .setCommandId(UUID.randomUUID().toString())
                    .build());

    assertThat(confirmed.getMediaId()).isEqualTo(intent.getMediaId());
    assertThat(confirmed.getStatus()).isEqualTo("QUARANTINED");
    assertThat(confirmed.getReasonCode()).isEmpty();
    assertThat(events).hasSize(1);
  }

  private String quarantinedMedia() {
    var intent = stub("incident").createUploadIntent(create("INCIDENT", 1024));
    stored = Optional.of(new StorageGateway.StoredObject(1024, SHA, "image/jpeg", "v1"));
    stub("incident")
        .confirmMediaUpload(
            ConfirmMediaUploadRequest.newBuilder()
                .setIntentId(intent.getIntentId())
                .setSha256(SHA)
                .setCommandId(UUID.randomUUID().toString())
                .build());
    return intent.getMediaId();
  }

  private static CompleteMediaValidationRequest.Builder completion(String mediaId) {
    return CompleteMediaValidationRequest.newBuilder()
        .setMediaId(mediaId)
        .setObjectVersion("v1")
        .setSha256(SHA)
        .setSizeBytes(1024)
        .setContentType("image/jpeg")
        .setOutcome("ACCEPTED")
        .setTaskId(UUID.randomUUID().toString());
  }

  @Test
  void theProcessorCompletesValidationAndRetriesAreIdempotent() {
    var mediaId = quarantinedMedia();
    events.clear();
    var request = completion(mediaId).build();

    var first = stub("processor").completeMediaValidation(request);
    var retry = stub("processor").completeMediaValidation(request);

    assertThat(first.getState()).isEqualTo("READY");
    assertThat(retry).isEqualTo(first);
    assertThat(events).hasSize(1);
    assertThat(events.get(0).type().wireName()).isEqualTo("MediaUploaded");
  }

  @Test
  void onlyTheProcessorMayCompleteValidation() {
    var mediaId = quarantinedMedia();
    refused(
        () -> stub("incident").completeMediaValidation(completion(mediaId).build()),
        Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
  }

  @Test
  void aDecidedMediaCannotBeDecidedAgainByAnotherTask() {
    var mediaId = quarantinedMedia();
    stub("processor").completeMediaValidation(completion(mediaId).build());
    refused(
        () -> stub("processor").completeMediaValidation(completion(mediaId).build()),
        Code.FAILED_PRECONDITION,
        "INVALID_STATE");
  }

  @Test
  void refreshRenewsTheTargetOfTheSameIntent() {
    var intent = stub("incident").createUploadIntent(create("INCIDENT", 1024));
    var refreshed =
        stub("incident")
            .refreshUploadIntent(
                RefreshUploadIntentRequest.newBuilder().setIntentId(intent.getIntentId()).build());
    assertThat(refreshed.getIntentId()).isEqualTo(intent.getIntentId());
    assertThat(refreshed.getMediaId()).isEqualTo(intent.getMediaId());
    assertThat(refreshed.getUploadTarget()).isNotEmpty();
  }

  @Test
  void aCitizenMayUploadIncidentPhotosButNotWorkMedia() {
    assertThat(stub("citizen").createUploadIntent(create("INCIDENT", 1024)).getMediaId())
        .isNotEmpty();
    refused(
        () -> stub("citizen").createUploadIntent(create("WORK", 1024)),
        Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
  }

  @Test
  void refusesACallWithoutAToken() {
    refused(
        () -> stub(null).createUploadIntent(create("INCIDENT", 1)),
        Code.UNAUTHENTICATED,
        "UNAUTHENTICATED");
  }

  @Test
  void refusesARoleThatDoesNotOwnTheKind() {
    refused(
        () -> stub("works").createUploadIntent(create("INCIDENT", 1)),
        Code.PERMISSION_DENIED,
        "AUTHORIZATION_DENIED");
  }

  @Test
  void mapsIdentityFailures() {
    authorityFailure = new CallerRejectedException(CallerRejectedException.Reason.UNAUTHENTICATED);
    refused(
        () -> stub("incident").createUploadIntent(create("INCIDENT", 1)),
        Code.UNAUTHENTICATED,
        "UNAUTHENTICATED");
    authorityFailure = new CallerAuthorityUnavailableException();
    refused(
        () -> stub("incident").createUploadIntent(create("INCIDENT", 1)),
        Code.UNAVAILABLE,
        "AUTHORIZATION_UNAVAILABLE");
  }

  @Test
  void mapsInvalidRequests() {
    refused(
        () -> stub("incident").createUploadIntent(create("INCIDENT", 5L * 1024 * 1024 + 1)),
        Code.INVALID_ARGUMENT,
        "UPLOAD_NOT_ALLOWED");
    refused(
        () -> stub("incident").createUploadIntent(create("BOGUS", 1)),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    refused(
        () ->
            stub("incident")
                .createUploadIntent(create("INCIDENT", 1).toBuilder().setSha256("xyz").build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
    refused(
        () ->
            stub("incident")
                .createUploadIntent(
                    create("INCIDENT", 1).toBuilder().setCommandId("1-2-3-4-5").build()),
        Code.INVALID_ARGUMENT,
        "INVALID_REQUEST");
  }

  @Test
  void mapsStateAndStorageFailures() {
    refused(
        () ->
            stub("incident")
                .confirmMediaUpload(
                    ConfirmMediaUploadRequest.newBuilder()
                        .setIntentId(UUID.randomUUID().toString())
                        .setSha256(SHA)
                        .setCommandId(UUID.randomUUID().toString())
                        .build()),
        Code.NOT_FOUND,
        "INTENT_NOT_FOUND");
    var intent = stub("incident").createUploadIntent(create("INCIDENT", 1024));
    refused(
        () ->
            stub("incident")
                .confirmMediaUpload(
                    ConfirmMediaUploadRequest.newBuilder()
                        .setIntentId(intent.getIntentId())
                        .setSha256(SHA)
                        .setCommandId(UUID.randomUUID().toString())
                        .build()),
        Code.FAILED_PRECONDITION,
        "OBJECT_NOT_UPLOADED");
    storageDown = true;
    refused(
        () -> stub("incident").createUploadIntent(create("INCIDENT", 1024)),
        Code.UNAVAILABLE,
        "STORAGE_UNAVAILABLE");
  }
}
