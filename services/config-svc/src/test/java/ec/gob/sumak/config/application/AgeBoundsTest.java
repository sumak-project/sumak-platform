package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Synthetic ranges with no policy meaning. */
class AgeBoundsTest {

  @Test
  void rangeIsInclusiveAtBothEnds() {
    var bounds = new AgeBounds(11, 97);

    assertThat(bounds.contains(11)).isTrue();
    assertThat(bounds.contains(97)).isTrue();
    assertThat(bounds.contains(10)).isFalse();
    assertThat(bounds.contains(98)).isFalse();
  }

  @Test
  void zeroAndASingleAgeRangeAreAccepted() {
    var bounds = new AgeBounds(0, 0);

    assertThat(bounds.contains(0)).isTrue();
    assertThat(bounds.contains(1)).isFalse();
  }

  @ParameterizedTest
  @CsvSource({"-1, 10", "11, 10", "-2, -1"})
  void invalidRangesAreRejected(int min, int max) {
    assertThatThrownBy(() -> new AgeBounds(min, max))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("age bounds");
  }
}
