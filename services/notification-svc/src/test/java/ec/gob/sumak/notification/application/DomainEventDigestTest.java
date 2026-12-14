package ec.gob.sumak.notification.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DomainEventDigestTest {
  private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final UUID REF = UUID.fromString("00000000-0000-4000-8000-000000000002");
  private static final Instant AT = Instant.parse("2026-12-07T10:00:00Z");

  private static DomainEvent event(String type, Instant at, Map<String, String> payload) {
    return new DomainEvent(ID, type, at, REF, payload);
  }

  @Test
  void isLowercaseSha256HexAndIgnoresPayloadFieldOrder() {
    var first = new LinkedHashMap<String, String>();
    first.put("a", "1");
    first.put("b", "2");
    var second = new LinkedHashMap<String, String>();
    second.put("b", "2");
    second.put("a", "1");
    assertThat(event("T", AT, first).digest()).matches("[0-9a-f]{64}");
    assertThat(event("T", AT, first).digest()).isEqualTo(event("T", AT, second).digest());
  }

  @Test
  void changesWithAnyContentField() {
    var base = event("T", AT, Map.of("a", "1")).digest();
    assertThat(event("U", AT, Map.of("a", "1")).digest()).isNotEqualTo(base);
    assertThat(event("T", AT.plusSeconds(1), Map.of("a", "1")).digest()).isNotEqualTo(base);
    assertThat(event("T", AT, Map.of("a", "2")).digest()).isNotEqualTo(base);
    assertThat(event("T", AT, Map.of("a", "1", "b", "")).digest()).isNotEqualTo(base);
    // Length prefixes keep "ab|c" and "a|bc" apart.
    assertThat(event("T", AT, Map.of("ab", "c")).digest())
        .isNotEqualTo(event("T", AT, Map.of("a", "bc")).digest());
  }
}
