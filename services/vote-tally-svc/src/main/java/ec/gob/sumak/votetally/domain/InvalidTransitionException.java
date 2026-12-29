package ec.gob.sumak.votetally.domain;

/** A tally run state change that the life cycle does not allow. The message holds fixed text. */
public class InvalidTransitionException extends RuntimeException {
  public InvalidTransitionException(String from, String to) {
    super("transition " + from + " -> " + to + " is not allowed");
  }
}
