package ec.gob.sumak.votetally.domain;

import java.util.HashSet;
import java.util.List;

/**
 * The choices of one anonymous sealed ballot (RF-VOTE-06): up to three options, each option once
 * and each rank once. Ranks need not be contiguous. The ballot carries no identity and no id.
 */
public record SealedBallot(List<BallotChoice> choices) {
  public SealedBallot {
    choices = List.copyOf(choices);
    if (choices.size() > BallotChoice.MAX_RANK) {
      throw new InvalidBallotException("a ballot has at most 3 choices");
    }
    var options = new HashSet<>();
    var ranks = new HashSet<>();
    for (var choice : choices) {
      if (!options.add(choice.optionRef())) {
        throw new InvalidBallotException("an option appears twice");
      }
      if (!ranks.add(choice.rank())) {
        throw new InvalidBallotException("a rank appears twice");
      }
    }
  }

  public static SealedBallot of(List<BallotChoice> choices) {
    return new SealedBallot(choices);
  }
}
