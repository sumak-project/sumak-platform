package ec.gob.sumak.votetally.domain;

/** A sealed ballot that breaks the choice rules. The message never carries option values. */
public class InvalidBallotException extends RuntimeException {
  public InvalidBallotException(String reason) {
    super(reason);
  }
}
