package ec.gob.sumak.votetally.domain;

import java.util.Map;
import java.util.UUID;

/** Result of counting a sealed set: how many ballots and the score of each ranked option. */
public record TallyOutcome(long ballotCount, Map<UUID, OptionScore> scores) {
  public TallyOutcome {
    if (ballotCount < 0) {
      throw new IllegalArgumentException("ballotCount must not be negative");
    }
    scores = Map.copyOf(scores);
  }
}
