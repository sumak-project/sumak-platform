package ec.gob.sumak.registry.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class NormalizedDocumentTest {
  @Test
  void normalizesCaseSpacesAndHyphens() {
    assertThat(NormalizedDocument.of(" 000-000 0001 ").value()).isEqualTo("0000000001");
    assertThat(NormalizedDocument.of("ab12345").value()).isEqualTo("AB12345");
  }

  @Test
  void rejectsBlankSymbolsAndBadLengthWithoutEchoingTheValue() {
    for (var bad : new String[] {"", "   ", "123", "12 34$56", "1".repeat(21)}) {
      assertThatThrownBy(() -> NormalizedDocument.of(bad))
          .isInstanceOf(InvalidRegistryDataException.class)
          .hasMessageNotContaining(bad.isBlank() ? "zzz" : bad.trim());
    }
    assertThatThrownBy(() -> NormalizedDocument.of(null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void toStringNeverExposesTheDocument() {
    assertThat(NormalizedDocument.of("0000000001").toString()).doesNotContain("0000000001");
  }
}
