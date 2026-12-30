package ec.gob.sumak.votetally.domain;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;

/** Pure counting function (rank 1/2/3 = 3/2/1 points) over in-memory sealed ballots. */
public final class Scoring {
  private Scoring() {}

  public static TallyOutcome tally(List<SealedBallot> ballots) {
    var votes = new HashMap<UUID, long[]>();
    for (var ballot : ballots) {
      for (var choice : ballot.choices()) {
        var counters = votes.computeIfAbsent(choice.optionRef(), key -> new long[2]);
        counters[0]++;
        counters[1] += choice.points();
      }
    }
    var scores = new HashMap<UUID, OptionScore>();
    votes.forEach((option, c) -> scores.put(option, new OptionScore(c[0], c[1])));
    return new TallyOutcome(ballots.size(), scores);
  }
}
