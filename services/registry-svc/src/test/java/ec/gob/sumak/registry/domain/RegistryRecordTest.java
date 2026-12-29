package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegistryRecordTest {
  private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");
  private static final LocalDate FROM = LocalDate.parse("2026-12-01");

  private static RegistryRecord record(LocalDate from, LocalDate until) {
    return RegistryRecord.create(
        UUID.randomUUID(),
        UUID.randomUUID(),
        "b".repeat(64),
        new byte[] {1, 2, 3},
        new byte[] {4, 5, 6},
        LocalDate.parse("1990-01-01"),
        UUID.randomUUID(),
        from,
        until,
        NOW);
  }

  @Test
  void createsActiveRecordWithOpenWindow() {
    var r = record(FROM, null);
    assertThat(r.status()).isEqualTo(RecordStatus.ACTIVE);
    assertThat(r.validUntil()).isEmpty();
    assertThat(r.rowVersion()).isEqualTo(1);
  }

  @Test
  void rejectsValidUntilBeforeValidFrom() {
    assertThatThrownBy(() -> record(FROM, FROM.minusDays(1)))
        .isInstanceOf(InvalidRegistryDataException.class);
  }

  @Test
  void acceptsValidUntilEqualToValidFrom() {
    assertThat(record(FROM, FROM).isValidOn(FROM)).isTrue();
  }

  @Test
  void validityWindowIsInclusiveAndOptionalEnd() {
    var open = record(FROM, null);
    assertThat(open.isValidOn(FROM.minusDays(1))).isFalse();
    assertThat(open.isValidOn(FROM)).isTrue();
    assertThat(open.isValidOn(FROM.plusYears(5))).isTrue();

    var closed = record(FROM, FROM.plusDays(10));
    assertThat(closed.isValidOn(FROM.plusDays(10))).isTrue();
    assertThat(closed.isValidOn(FROM.plusDays(11))).isFalse();
  }

  @Test
  void rejectsInvalidHmacAndEmptyCiphertext() {
    assertThatThrownBy(
            () ->
                RegistryRecord.create(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "short",
                    new byte[] {1},
                    new byte[] {1},
                    LocalDate.parse("1990-01-01"),
                    UUID.randomUUID(),
                    FROM,
                    null,
                    NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
    assertThatThrownBy(
            () ->
                RegistryRecord.create(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    "b".repeat(64),
                    new byte[0],
                    new byte[] {1},
                    LocalDate.parse("1990-01-01"),
                    UUID.randomUUID(),
                    FROM,
                    null,
                    NOW))
        .isInstanceOf(InvalidRegistryDataException.class);
  }

  @Test
  void toStringNeverExposesPersonalData() {
    var text = record(FROM, null).toString();
    assertThat(text)
        .doesNotContain("b".repeat(64))
        .doesNotContain("1990")
        .doesNotContain("[1, 2, 3]");
  }

  @Test
  void ciphertextIsDefensivelyCopied() {
    var source = new byte[] {9, 9};
    var r =
        RegistryRecord.create(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "b".repeat(64),
            source,
            new byte[] {1},
            LocalDate.parse("1990-01-01"),
            UUID.randomUUID(),
            FROM,
            null,
            NOW);
    source[0] = 0;
    assertThat(r.documentCipher()[0]).isEqualTo((byte) 9);
  }
}
