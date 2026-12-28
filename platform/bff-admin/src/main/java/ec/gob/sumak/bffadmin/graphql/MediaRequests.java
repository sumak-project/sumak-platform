package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadRequest;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentRequest;
import ec.gob.sumak.contracts.media.v1.RefreshUploadIntentRequest;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Translates GraphQL arguments into media-svc requests. The shape of every value is checked here so
 * a malformed upload never reaches the backend; media-svc still enforces its own limits.
 */
final class MediaRequests {
  /** Same bound as the default limit of media-svc. */
  static final long MAX_SIZE_BYTES = 5_242_880L;

  private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
  private static final Set<String> CONTENT_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

  record CreateUploadIntentInput(
      String resourceKind, String contentType, long sizeBytes, String sha256, String commandId) {
    @Override
    public String toString() {
      return "CreateUploadIntentInput";
    }
  }

  record ConfirmMediaUploadInput(String intentId, String sha256, String commandId) {
    @Override
    public String toString() {
      return "ConfirmMediaUploadInput";
    }
  }

  private MediaRequests() {}

  static CreateUploadIntentRequest.Builder create(CreateUploadIntentInput input) {
    if (!"INCIDENT".equals(input.resourceKind())
        || !CONTENT_TYPES.contains(input.contentType())
        || input.sizeBytes() < 1
        || input.sizeBytes() > MAX_SIZE_BYTES) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return CreateUploadIntentRequest.newBuilder()
        .setResourceKind(input.resourceKind())
        .setContentType(input.contentType())
        .setSizeBytes(input.sizeBytes())
        .setSha256(sha256(input.sha256()))
        .setCommandId(Wire.uuid(input.commandId()));
  }

  static ConfirmMediaUploadRequest.Builder confirm(ConfirmMediaUploadInput input) {
    return ConfirmMediaUploadRequest.newBuilder()
        .setIntentId(Wire.uuid(input.intentId()))
        .setSha256(sha256(input.sha256()))
        .setCommandId(Wire.uuid(input.commandId()));
  }

  static RefreshUploadIntentRequest.Builder refresh(String intentId) {
    return RefreshUploadIntentRequest.newBuilder().setIntentId(Wire.uuid(intentId));
  }

  private static String sha256(String value) {
    if (value == null || !SHA256.matcher(value).matches()) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return value;
  }
}
