package ec.gob.sumak.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.media.application.port.CallerRejectedException;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** RF-MEDIA citizen flow: a citizen photographs an incident (5 MB per photo, 5 per incident). */
class IncidentCitizenUploadTest {
  private final InMemoryMedia store = new InMemoryMedia();
  private final CreateUploadIntentService service =
      new CreateUploadIntentService(
          store,
          store,
          new FakeStorage(),
          new DirectUnitOfWork(),
          Fixtures.CLOCK,
          UploadPolicy.parse(Fixtures.LIMITS),
          Duration.ofSeconds(300));

  private static CreateUploadIntentCommand incident(long size) {
    return new CreateUploadIntentCommand(
        ResourceKind.INCIDENT, "image/jpeg", size, Fixtures.SHA, UUID.randomUUID());
  }

  @Test
  void aCitizenMayCreateAnIncidentUploadUpToFiveMegabytes() {
    var result = service.create(incident(5L * 1024 * 1024), Fixtures.citizen());
    assertThat(store.media.get(result.mediaId()).resourceKind()).isEqualTo(ResourceKind.INCIDENT);
  }

  @Test
  void aCitizenPhotoOverFiveMegabytesIsRefusedByPolicy() {
    assertThatThrownBy(() -> service.create(incident(5L * 1024 * 1024 + 1), Fixtures.citizen()))
        .isInstanceOf(UploadNotAllowedException.class);
  }

  @Test
  void aCitizenCannotUploadForOtherResourceKinds() {
    for (var kind :
        new ResourceKind[] {ResourceKind.WORK, ResourceKind.REPORT, ResourceKind.REGISTRY}) {
      var command =
          new CreateUploadIntentCommand(kind, "image/png", 10, Fixtures.SHA, UUID.randomUUID());
      assertThatThrownBy(() -> service.create(command, Fixtures.citizen()))
          .isInstanceOf(CallerRejectedException.class);
    }
  }

  @Test
  void policyExposesTheFivePhotosPerIncidentLimit() {
    assertThat(UploadPolicy.MAX_INCIDENT_PHOTOS).isEqualTo(5);
    assertThat(UploadPolicy.parse(Fixtures.LIMITS).withinCount(ResourceKind.INCIDENT, 5)).isTrue();
    assertThat(UploadPolicy.parse(Fixtures.LIMITS).withinCount(ResourceKind.INCIDENT, 6)).isFalse();
    assertThat(UploadPolicy.parse(Fixtures.LIMITS).withinCount(ResourceKind.WORK, 99)).isTrue();
  }
}
