package ec.gob.sumak.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.media.domain.ResourceKind;
import org.junit.jupiter.api.Test;

class UploadPolicyTest {
  private static final UploadPolicy POLICY = UploadPolicy.parse(Fixtures.LIMITS);

  @Test
  void acceptsContentWithinTheLimitOfItsKind() {
    POLICY.validate(ResourceKind.INCIDENT, "image/jpeg", 5L * 1024 * 1024);
    POLICY.validate(ResourceKind.WORK, "image/png", 10L * 1024 * 1024);
    POLICY.validate(ResourceKind.REPORT, "application/pdf", 25L * 1024 * 1024);
    POLICY.validate(ResourceKind.REPORT, "audio/mpeg", 50L * 1024 * 1024);
  }

  @Test
  void refusesOverLimitUnknownTypeAndNonPositiveSize() {
    assertThatThrownBy(
            () -> POLICY.validate(ResourceKind.INCIDENT, "image/jpeg", 5L * 1024 * 1024 + 1))
        .isInstanceOf(UploadNotAllowedException.class);
    assertThatThrownBy(() -> POLICY.validate(ResourceKind.INCIDENT, "application/pdf", 10))
        .isInstanceOf(UploadNotAllowedException.class);
    assertThatThrownBy(() -> POLICY.validate(ResourceKind.REGISTRY, "image/jpeg", 10))
        .isInstanceOf(UploadNotAllowedException.class);
    assertThatThrownBy(() -> POLICY.validate(ResourceKind.WORK, "image/png", 0))
        .isInstanceOf(UploadNotAllowedException.class);
  }

  @Test
  void contentTypeIsComparedCaseInsensitively() {
    POLICY.validate(ResourceKind.WORK, "IMAGE/PNG", 1);
  }

  @Test
  void rejectsAMalformedConfiguration() {
    assertThatThrownBy(() -> UploadPolicy.parse("INCIDENT:image/jpeg"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> UploadPolicy.parse("BOGUS:image/jpeg=1"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> UploadPolicy.parse("WORK:image/jpeg=0"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(UploadPolicy.parse("WORK:image/jpeg=1").limitFor(ResourceKind.WORK, "image/jpeg"))
        .contains(1L);
  }
}
