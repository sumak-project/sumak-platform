package ec.gob.sumak.media.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MediaObjectTest {
  private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");

  private static MediaObject pending() {
    return MediaObject.pending(
        UUID.randomUUID(),
        UUID.randomUUID(),
        ResourceKind.INCIDENT,
        "incident/abc",
        "image/jpeg",
        1024,
        "a".repeat(64),
        NOW);
  }

  @Test
  void startsPendingPrivateAtVersionOne() {
    var media = pending();
    assertThat(media.status()).isEqualTo(MediaStatus.PENDING);
    assertThat(media.classification()).isEqualTo(Classification.PRIVATE);
    assertThat(media.version()).isEqualTo(1);
  }

  @Test
  void walksTheHappyPathToReadyAndDeleted() {
    var media = pending().uploaded().quarantined("v1").accepted(NOW).deleted();
    assertThat(media.status()).isEqualTo(MediaStatus.DELETED);
    assertThat(media.version()).isEqualTo(5);
  }

  @Test
  void keepsTheObjectVersionAndApprovalTime() {
    var ready = pending().uploaded().quarantined("v1").accepted(NOW);
    assertThat(ready.objectVersion()).isEqualTo("v1");
    assertThat(ready.approvedAt()).isEqualTo(NOW);
  }

  @Test
  void rejectionIsPossibleFromUploadedAndQuarantinedAndRejectedCanBeDeleted() {
    assertThat(pending().uploaded().rejected().status()).isEqualTo(MediaStatus.REJECTED);
    var rejected = pending().uploaded().quarantined("v1").rejected();
    assertThat(rejected.deleted().status()).isEqualTo(MediaStatus.DELETED);
  }

  @Test
  void refusesAnyOtherTransition() {
    assertThatThrownBy(() -> pending().quarantined("v1"))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> pending().accepted(NOW))
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> pending().rejected()).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> pending().deleted()).isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> pending().uploaded().uploaded())
        .isInstanceOf(InvalidTransitionException.class);
    assertThatThrownBy(() -> pending().uploaded().quarantined("v").rejected().accepted(NOW))
        .isInstanceOf(InvalidTransitionException.class);
  }

  @Test
  void refusesInvalidConstruction() {
    assertThatThrownBy(
            () ->
                MediaObject.pending(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    ResourceKind.WORK,
                    "k",
                    "image/png",
                    -1,
                    "a".repeat(64),
                    NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                MediaObject.pending(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    ResourceKind.WORK,
                    "k",
                    "image/png",
                    1,
                    "xyz",
                    NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
