package ec.gob.sumak.incident.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** SCRUM-376: an incident carries at most 5 distinct media references. */
class IncidentMediaTest {
  private static final Instant NOW = Instant.parse("2026-12-28T12:00:00Z");

  private static Incident incident(List<UUID> mediaIds) {
    return new Incident(
        UUID.randomUUID(),
        UUID.randomUUID(),
        null,
        "ROAD",
        "summary",
        "description",
        null,
        IncidentStatus.VALIDATING,
        null,
        UUID.randomUUID(),
        1,
        NOW,
        NOW,
        mediaIds);
  }

  private static List<UUID> ids(int count) {
    var list = new ArrayList<UUID>();
    for (int i = 0; i < count; i++) {
      list.add(UUID.randomUUID());
    }
    return list;
  }

  @Test
  void noMediaIsAllowedAndTheLegacyConstructorMeansNone() {
    assertThat(incident(List.of()).mediaIds()).isEmpty();
    var legacy =
        new Incident(
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            "ROAD",
            "s",
            "d",
            null,
            IncidentStatus.VALIDATING,
            null,
            UUID.randomUUID(),
            1,
            NOW,
            NOW);
    assertThat(legacy.mediaIds()).isEmpty();
  }

  @Test
  void upToFiveDistinctReferencesKeepTheirOrder() {
    var five = ids(5);
    assertThat(incident(five).mediaIds()).containsExactlyElementsOf(five);
  }

  @Test
  void moreThanFiveIsRejected() {
    assertThatThrownBy(() -> incident(ids(6)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("at most 5");
  }

  @Test
  void duplicatesAreRejected() {
    var id = UUID.randomUUID();
    assertThatThrownBy(() -> incident(List.of(id, UUID.randomUUID(), id)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("duplicate");
  }

  @Test
  void nullEntriesAreRejected() {
    assertThatThrownBy(() -> incident(Arrays.asList(UUID.randomUUID(), null)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theListIsImmutableAndNeverPrintedInToString() {
    var five = ids(2);
    var incident = incident(five);
    assertThatThrownBy(() -> incident.mediaIds().add(UUID.randomUUID()))
        .isInstanceOf(UnsupportedOperationException.class);
    assertThat(incident.toString()).doesNotContain(five.get(0).toString());
  }
}
