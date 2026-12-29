package ec.gob.sumak.votetally.domain;

/** Ballots that ranked an option and the points they gave it: votes <= points <= 3 * votes. */
public record OptionScore(long votes, long points) {
  public OptionScore {
    if (votes < 0 || points < votes || points > BallotChoice.MAX_RANK * votes) {
      throw new IllegalArgumentException("score breaks votes <= points <= 3 * votes");
    }
  }
}
