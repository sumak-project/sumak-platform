package ec.gob.sumak.works.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.works.domain.Work;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublishedWorksQueryServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");

  private final InMemoryWorks store = new InMemoryWorks();
  private final PublishedWorksQueryService service = new PublishedWorksQueryService(store);
  private final UUID parish = UUID.randomUUID();

  @Test
  void pagesCoverEveryPublishedWorkOnceEvenWithEqualTimes() {
    for (int i = 0; i < 5; i++) {
      store.publishedAt(parish, NOW);
    }
    store.draft(parish);

    var seen = new ArrayList<UUID>();
    var cursor = "";
    do {
      var page = service.page(null, 2, cursor);
      page.items().stream().map(Work::id).forEach(seen::add);
      cursor = page.nextCursor();
    } while (!cursor.isEmpty());

    assertThat(seen).hasSize(5).doesNotHaveDuplicates();
  }

  @Test
  void filtersByParishAndAppliesTheDefaultSize() {
    for (int i = 0; i < 25; i++) {
      store.publishedAt(parish, NOW.plusSeconds(i));
    }
    var other = store.publishedAt(UUID.randomUUID(), NOW);

    assertThat(service.page(parish, 0, null).items()).hasSize(20);
    assertThat(service.page(other.parishRef(), 0, null).items()).containsExactly(other);
    assertThat(service.page(other.parishRef(), 0, null).nextCursor()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(ints = {-1, 51})
  void refusesPageSizesOutOfRange(int first) {
    assertThatThrownBy(() -> service.page(null, first, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"one-part", "yesterday|a1000000-0000-4000-8000-000000000001", "a|b|c"})
  void refusesForgedCursors(String text) {
    var cursor = Base64.getUrlEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> service.page(null, 10, cursor))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.page(null, 10, "%%%"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
