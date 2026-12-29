package ec.gob.sumak.votetally.domain;

import java.util.Objects;
import java.util.UUID;

/** One ranked option of a sealed ballot: rank 1, 2 or 3 is worth 3, 2 or 1 points. */
public record BallotChoice(UUID optionRef, int rank) {
  public static final int MAX_RANK = 3;

  public BallotChoice {
    Objects.requireNonNull(optionRef, "optionRef");
    if (rank < 1 || rank > MAX_RANK) {
      throw new IllegalArgumentException("rank must be between 1 and " + MAX_RANK);
    }
  }

  public int points() {
    return MAX_RANK + 1 - rank;
  }
}
