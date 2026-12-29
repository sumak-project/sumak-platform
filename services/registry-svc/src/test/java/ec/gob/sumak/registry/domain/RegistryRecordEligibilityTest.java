package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegistryRecordEligibilityTest {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

  private static RegistryRecord record(RecordStatus status, String from, String until) {
    return RegistryRecord.restore(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "a".repeat(64),
        new byte[] {1},
        new byte[] {2},
        LocalDate.parse("1990-01-01"),
        UUID.randomUUID(),
        status,
        LocalDate.parse(from),
        until == null ? null : LocalDate.parse(until),
        NOW,
        NOW,
        3);
  }

  @Test
  void eligibleOnlyWhenActiveAndInsideTheWindow() {
    var day = LocalDate.parse("2026-12-29");
    assertThat(record(RecordStatus.ACTIVE, "2026-01-01", null).isEligibleOn(day)).isTrue();
    assertThat(record(RecordStatus.ACTIVE, "2026-12-29", "2026-12-29").isEligibleOn(day)).isTrue();
    assertThat(record(RecordStatus.INACTIVE, "2026-01-01", null).isEligibleOn(day)).isFalse();
    assertThat(record(RecordStatus.ACTIVE, "2026-12-30", null).isEligibleOn(day)).isFalse();
    assertThat(record(RecordStatus.ACTIVE, "2026-01-01", "2026-12-28").isEligibleOn(day)).isFalse();
  }
}
