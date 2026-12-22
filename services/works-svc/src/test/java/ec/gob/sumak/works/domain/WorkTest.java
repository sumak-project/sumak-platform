package ec.gob.sumak.works.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class WorkTest {
  private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

  private static Work work(WorkStatus status) {
    return new Work(
        UUID.randomUUID(), "Synthetic work", UUID.randomUUID(), status, null, 0, 1, null);
  }

  @Test
  void publishingADraftPlansItAndBumpsBothVersions() {
    var incident = UUID.randomUUID();
    var published = work(WorkStatus.DRAFT).publish(incident, NOW);

    assertThat(published.status()).isEqualTo(WorkStatus.PLANNED);
    assertThat(published.publishedAt()).isEqualTo(NOW);
    assertThat(published.publicationVersion()).isEqualTo(1);
    assertThat(published.version()).isEqualTo(2);
    assertThat(published.incidentRef()).isEqualTo(incident);
  }

  @ParameterizedTest
  @EnumSource(value = WorkStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "DRAFT")
  void onlyADraftCanBePublished(WorkStatus status) {
    assertThatThrownBy(() -> work(status).publish(null, NOW))
        .isInstanceOf(WorkNotPublishableException.class);
  }
}
