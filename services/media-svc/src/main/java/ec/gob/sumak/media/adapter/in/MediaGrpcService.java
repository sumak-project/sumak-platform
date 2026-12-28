package ec.gob.sumak.media.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadRequest;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadResponse;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentRequest;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentResponse;
import ec.gob.sumak.contracts.media.v1.MediaServiceGrpc;
import ec.gob.sumak.media.adapter.MediaTelemetry;
import ec.gob.sumak.media.application.AuthorizeMediaAccessService;
import ec.gob.sumak.media.application.ConfirmMediaUploadCommand;
import ec.gob.sumak.media.application.ConfirmMediaUploadService;
import ec.gob.sumak.media.application.CreateUploadIntentCommand;
import ec.gob.sumak.media.application.CreateUploadIntentService;
import ec.gob.sumak.media.domain.ResourceKind;
import ec.gob.sumak.support.BearerTokenInterceptor;
import ec.gob.sumak.support.GrpcCalls;
import io.grpc.stub.StreamObserver;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Inbound adapter of {@code sumak.media.v1.MediaService}. Every call is authorized here with the
 * caller's access token, whatever a gateway or BFF already checked. The upload target is only
 * copied into the response; it is never logged.
 */
public final class MediaGrpcService extends MediaServiceGrpc.MediaServiceImplBase {
  private static final Logger LOG = LoggerFactory.getLogger(MediaGrpcService.class);
  private static final String SERVICE = "sumak.media.v1.MediaService";

  private final AuthorizeMediaAccessService access;
  private final CreateUploadIntentService creation;
  private final ConfirmMediaUploadService confirmation;
  private final GrpcCalls calls;

  public MediaGrpcService(
      AuthorizeMediaAccessService access,
      CreateUploadIntentService creation,
      ConfirmMediaUploadService confirmation,
      MediaTelemetry telemetry) {
    this.access = access;
    this.creation = creation;
    this.confirmation = confirmation;
    this.calls = new GrpcCalls(LOG, SERVICE, telemetry, GrpcErrorMapper::toStatus);
  }

  @Override
  public void createUploadIntent(
      CreateUploadIntentRequest request, StreamObserver<CreateUploadIntentResponse> observer) {
    calls.handle(
        "CreateUploadIntent",
        observer,
        () -> {
          var caller = access.requireInstitutional(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var command =
              new CreateUploadIntentCommand(
                  kind(request.getResourceKind()),
                  request.getContentType(),
                  request.getSizeBytes(),
                  request.getSha256(),
                  uuid(request.getCommandId()));
          var result = creation.create(command, caller);
          return CreateUploadIntentResponse.newBuilder()
              .setMediaId(result.mediaId().toString())
              .setIntentId(result.intentId().toString())
              .setUploadTarget(result.target().value())
              .setExpiresAt(
                  Timestamp.newBuilder()
                      .setSeconds(result.expiresAt().getEpochSecond())
                      .setNanos(result.expiresAt().getNano()))
              .build();
        });
  }

  @Override
  public void confirmMediaUpload(
      ConfirmMediaUploadRequest request, StreamObserver<ConfirmMediaUploadResponse> observer) {
    calls.handle(
        "ConfirmMediaUpload",
        observer,
        () -> {
          var caller = access.requireInstitutional(BearerTokenInterceptor.ACCESS_TOKEN.get());
          var command =
              new ConfirmMediaUploadCommand(
                  uuid(request.getIntentId()), request.getSha256(), uuid(request.getCommandId()));
          var result = confirmation.confirm(command, caller);
          var response =
              ConfirmMediaUploadResponse.newBuilder()
                  .setMediaId(result.mediaId().toString())
                  .setStatus(result.status().name())
                  .setVersion(result.version());
          if (result.reasonCode() != null) {
            response.setReasonCode(result.reasonCode());
          }
          return response.build();
        });
  }

  private static ResourceKind kind(String value) {
    try {
      return ResourceKind.valueOf(value);
    } catch (IllegalArgumentException unknown) {
      throw new IllegalArgumentException("resource_kind is not known", unknown);
    }
  }

  private static UUID uuid(String value) {
    // UUID.fromString accepts shortened groups; the canonical form is required.
    var parsed = UUID.fromString(value);
    if (!parsed.toString().equalsIgnoreCase(value)) {
      throw new IllegalArgumentException("not a UUID");
    }
    return parsed;
  }
}
