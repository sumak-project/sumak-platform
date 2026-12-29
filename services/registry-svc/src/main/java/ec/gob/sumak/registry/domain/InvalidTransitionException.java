package ec.gob.sumak.registry.domain;

/** A batch state change that the life cycle does not allow. The message holds fixed text only. */
public class InvalidTransitionException extends RuntimeException {
  public InvalidTransitionException(String from, String to) {
    super("transition " + from + " -> " + to + " is not allowed");
  }
}
