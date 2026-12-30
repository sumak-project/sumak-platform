package ec.gob.sumak.voteeligibility.application.port;

/** The urna could not be reached (outage, timeout, open circuit or credential problem). */
public class BallotUnavailableException extends RuntimeException {
  public BallotUnavailableException() {
    super("ballot is unavailable");
  }
}
