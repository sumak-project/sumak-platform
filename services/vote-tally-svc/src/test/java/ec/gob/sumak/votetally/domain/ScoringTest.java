package ec.gob.sumak.votetally.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ScoringTest {
  private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
  private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
  private static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000000c");

  private static SealedBallot ballot(BallotChoice... choices) {
    return SealedBallot.of(List.of(choices));
  }

  @Test
  void ranksWorthThreeTwoOnePoints() {
    assertThat(new BallotChoice(A, 1).points()).isEqualTo(3);
    assertThat(new BallotChoice(A, 2).points()).isEqualTo(2);
    assertThat(new BallotChoice(A, 3).points()).isEqualTo(1);
  }

  @Test
  void rankOutsideOneToThreeIsRejected() {
    assertThatThrownBy(() -> new BallotChoice(A, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new BallotChoice(A, 4)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aBallotHasUpToThreeDistinctOptionsAndRanks() {
    assertThat(SealedBallot.of(List.of()).choices()).isEmpty();
    assertThatThrownBy(
            () ->
                ballot(
                    new BallotChoice(A, 1),
                    new BallotChoice(B, 2),
                    new BallotChoice(C, 3),
                    new BallotChoice(UUID.randomUUID(), 3)))
        .isInstanceOf(InvalidBallotException.class);
    assertThatThrownBy(() -> ballot(new BallotChoice(A, 1), new BallotChoice(A, 2)))
        .as("same option twice")
        .isInstanceOf(InvalidBallotException.class);
    assertThatThrownBy(() -> ballot(new BallotChoice(A, 1), new BallotChoice(B, 1)))
        .as("same rank twice")
        .isInstanceOf(InvalidBallotException.class);
  }

  @Test
  void rankTwoWithoutRankOneIsValid() {
    var ballot = ballot(new BallotChoice(B, 2));
    assertThat(ballot.choices()).hasSize(1);
  }

  @Test
  void sumsVotesAndWeightedPointsPerOption() {
    var outcome =
        Scoring.tally(
            List.of(
                ballot(new BallotChoice(A, 1), new BallotChoice(B, 2), new BallotChoice(C, 3)),
                ballot(new BallotChoice(B, 1), new BallotChoice(A, 2)),
                ballot(new BallotChoice(A, 3)),
                ballot()));
    assertThat(outcome.ballotCount()).isEqualTo(4);
    assertThat(outcome.scores().get(A)).isEqualTo(new OptionScore(3, 6));
    assertThat(outcome.scores().get(B)).isEqualTo(new OptionScore(2, 5));
    assertThat(outcome.scores().get(C)).isEqualTo(new OptionScore(1, 1));
  }

  @Test
  void noBallotsGivesAnEmptyOutcome() {
    var outcome = Scoring.tally(List.of());
    assertThat(outcome.ballotCount()).isZero();
    assertThat(outcome.scores()).isEmpty();
  }

  @Test
  void scoreInvariantsAreEnforced() {
    assertThatThrownBy(() -> new OptionScore(2, 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OptionScore(2, 7)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OptionScore(-1, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThat(new OptionScore(2, 6)).isNotNull();
  }
}
