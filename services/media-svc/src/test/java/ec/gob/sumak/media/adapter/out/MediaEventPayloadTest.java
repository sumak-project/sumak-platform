package ec.gob.sumak.media.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.media.application.port.MediaEvent;
import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Payloads follow docs/11_Contratos/01_Comunicacion_y_eventos.md and carry no private data. */
class MediaEventPayloadTest {
  private static final UUID MEDIA = UUID.randomUUID();

  private static MediaEvent event(MediaEvent.Type type, MediaStatus status, String reason) {
    return new MediaEvent(
        UUID.randomUUID(),
        Instant.parse("2026-12-28T10:00:00Z"),
        type,
        MEDIA,
        4,
        ResourceKind.INCIDENT,
        status,
        reason);
  }

  @Test
  void mediaUploadedCarriesMediaRefStatusReadyResourceKindAndVersion() {
    var payload =
        PostgresOutboxStore.payload(event(MediaEvent.Type.MEDIA_UPLOADED, MediaStatus.READY, null));
    assertThat(payload)
        .containsEntry("mediaRef", MEDIA.toString())
        .containsEntry("status", "READY")
        .containsEntry("resourceKind", "INCIDENT")
        .containsEntry("version", 4L)
        .doesNotContainKey("reasonCode")
        .doesNotContainKeys("latitude", "longitude", "capturedAt", "capture");
  }

  @Test
  void mediaRejectedCarriesReasonCodeStateAndVersion() {
    var payload =
        PostgresOutboxStore.payload(
            event(MediaEvent.Type.MEDIA_REJECTED, MediaStatus.REJECTED, "MALWARE"));
    assertThat(payload)
        .containsEntry("mediaRef", MEDIA.toString())
        .containsEntry("reasonCode", "MALWARE")
        .containsEntry("state", "REJECTED")
        .containsEntry("version", 4L);
  }

  @Test
  void mediaExpiredCarriesMediaRefStateAndVersion() {
    var payload =
        PostgresOutboxStore.payload(
            event(MediaEvent.Type.MEDIA_EXPIRED, MediaStatus.DELETED, null));
    assertThat(payload)
        .containsEntry("mediaRef", MEDIA.toString())
        .containsEntry("state", "DELETED")
        .containsEntry("version", 4L);
  }

  @Test
  void wireNamesAndTopicsFollowTheKebabConvention() {
    assertThat(MediaEvent.Type.MEDIA_UPLOADED.wireName()).isEqualTo("MediaUploaded");
    assertThat(MediaEvent.Type.MEDIA_EXPIRED.wireName()).isEqualTo("MediaExpired");
    assertThat(KafkaEventPublisher.topicFor(MediaEvent.Type.MEDIA_UPLOADED))
        .isEqualTo("sumak.media.media-uploaded.v1");
    assertThat(KafkaEventPublisher.topicFor(MediaEvent.Type.MEDIA_UPLOAD_CONFIRMED))
        .isEqualTo("sumak.media.media-upload-confirmed.v1");
    assertThat(KafkaEventPublisher.topicFor(MediaEvent.Type.MEDIA_REJECTED))
        .isEqualTo("sumak.media.media-rejected.v1");
    assertThat(KafkaEventPublisher.topicFor(MediaEvent.Type.MEDIA_EXPIRED))
        .isEqualTo("sumak.media.media-expired.v1");
  }
}
