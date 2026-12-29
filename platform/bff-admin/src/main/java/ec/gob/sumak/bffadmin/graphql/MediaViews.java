package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadResponse;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentResponse;
import java.time.Instant;
import java.util.List;

/**
 * Response types of the media contract. The target and the signed headers are secrets of the
 * upload: {@code toString} never prints them.
 */
final class MediaViews {
  record UploadHeader(String name, String value) {
    @Override
    public String toString() {
      return "UploadHeader";
    }
  }

  record UploadIntent(
      String mediaId,
      String intentId,
      String uploadTarget,
      Instant expiresAt,
      List<UploadHeader> headers) {
    @Override
    public String toString() {
      return "UploadIntent";
    }
  }

  record MediaUploadConfirmation(String mediaId, String status, String reasonCode) {}

  private MediaViews() {}

  static UploadIntent intent(CreateUploadIntentResponse source) {
    return new UploadIntent(
        source.getMediaId(),
        source.getIntentId(),
        source.getUploadTarget(),
        source.hasExpiresAt() ? Wire.instant(source.getExpiresAt()) : null,
        source.getHeadersMap().entrySet().stream()
            .sorted(java.util.Map.Entry.comparingByKey())
            .map(entry -> new UploadHeader(entry.getKey(), entry.getValue()))
            .toList());
  }

  static MediaUploadConfirmation confirmation(ConfirmMediaUploadResponse source) {
    return new MediaUploadConfirmation(
        source.getMediaId(),
        source.getStatus(),
        source.getReasonCode().isEmpty() ? null : source.getReasonCode());
  }
}
