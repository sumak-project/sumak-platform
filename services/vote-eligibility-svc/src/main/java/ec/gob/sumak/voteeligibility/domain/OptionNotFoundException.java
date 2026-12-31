package ec.gob.sumak.voteeligibility.domain;

/** The process has no option with the requested id. */
public final class OptionNotFoundException extends RuntimeException {
  public OptionNotFoundException() {
    super("option not found in the process");
  }
}
