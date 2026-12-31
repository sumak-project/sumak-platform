package ec.gob.sumak.voteeligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VoteProjectTest {
  private static VoteProject project(String name, String duration, String cost) {
    return new VoteProject(
        UUID.randomUUID(),
        name,
        null,
        new BigDecimal(duration),
        DurationUnit.WEEKS,
        new BigDecimal(cost));
  }

  @Test
  void normalizesScaleOfDurationAndCost() {
    var p = project("Paving", "3", "40000");
    assertThat(p.durationValue().toPlainString()).isEqualTo("3.0");
    assertThat(p.costUsd().toPlainString()).isEqualTo("40000.00");
  }

  @Test
  void rejectsInvalidValues() {
    assertThatThrownBy(() -> project(" ", "1", "1"))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> project("x", "0", "1"))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> project("x", "1.25", "1"))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> project("x", "1", "-1"))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> project("x", "1", "1.001"))
        .isInstanceOf(InvalidVoteProcessException.class);
  }

  @Test
  void presentationRejectsABadIconAndAudio() {
    assertThatThrownBy(() -> new OptionPresentation(null, null, null, "Bad Icon", null, null))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> new OptionPresentation(null, null, null, null, null, 3601))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThat(new OptionPresentation(null, null, null, "car", ProgramTint.BLUE, 0).icon())
        .isEqualTo("car");
  }
}
