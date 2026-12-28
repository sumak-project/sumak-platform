package ec.gob.sumak.media.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** EXIF capture data stays in the internal record and never reaches a public copy (RF-MEDIA-06). */
class MediaCaptureTest {
  private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");
  private static final CaptureMetadata CAPTURE =
      new CaptureMetadata(Instant.parse("2026-12-27T08:30:00Z"), -0.180653, -78.467838);

  private static MediaObject ready() {
    return MediaObject.pending(
            UUID.randomUUID(),
            UUID.randomUUID(),
            ResourceKind.INCIDENT,
            "incident/abc",
            "image/jpeg",
            1024,
            "a".repeat(64),
            NOW)
        .uploaded()
        .quarantined("v1")
        .withCapture(CAPTURE)
        .accepted(NOW);
  }

  @Test
  void theInternalRecordKeepsTheCaptureMetadata() {
    assertThat(ready().capture()).isEqualTo(CAPTURE);
  }

  @Test
  void aNewMediaObjectHasNoCaptureMetadata() {
    var media =
        MediaObject.pending(
            UUID.randomUUID(),
            UUID.randomUUID(),
            ResourceKind.WORK,
            "work/abc",
            "image/png",
            10,
            "b".repeat(64),
            NOW);
    assertThat(media.capture()).isNull();
  }

  @Test
  void aPublicCopyNeverCarriesCaptureDateOrCoordinates() {
    var names =
        Arrays.stream(PublicMediaCopy.class.getRecordComponents())
            .map(RecordComponent::getName)
            .toList();
    assertThat(names).doesNotContain("capture", "capturedAt", "latitude", "longitude");
    var copy = ready().publicCopy();
    assertThat(copy.toString()).doesNotContain("-0.18").doesNotContain("-78.46");
    assertThat(copy.mediaRef()).isNotNull();
  }

  @Test
  void onlyAReadyObjectHasAPublicCopy() {
    var quarantined =
        MediaObject.pending(
                UUID.randomUUID(),
                UUID.randomUUID(),
                ResourceKind.INCIDENT,
                "incident/abc",
                "image/jpeg",
                1,
                "a".repeat(64),
                NOW)
            .uploaded()
            .quarantined("v1");
    assertThatThrownBy(quarantined::publicCopy).isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void coordinatesAreRedactedInToStringSoLogsCannotLeakThem() {
    assertThat(CAPTURE.toString()).doesNotContain("-0.18").doesNotContain("-78.46");
    assertThat(ready().toString()).doesNotContain("-0.18").doesNotContain("-78.46");
  }

  @Test
  void rejectsOutOfRangeCoordinates() {
    assertThatThrownBy(() -> new CaptureMetadata(null, 91.0, 0.0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CaptureMetadata(null, 0.0, 181.0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CaptureMetadata(null, 1.0, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aPendingObjectThatExpiresIsDeletedAndNothingElseCanExpire() {
    var pending =
        MediaObject.pending(
            UUID.randomUUID(),
            UUID.randomUUID(),
            ResourceKind.INCIDENT,
            "incident/abc",
            "image/jpeg",
            1,
            "a".repeat(64),
            NOW);
    assertThat(pending.expired().status()).isEqualTo(MediaStatus.DELETED);
    assertThatThrownBy(() -> ready().expired()).isInstanceOf(InvalidTransitionException.class);
  }
}
