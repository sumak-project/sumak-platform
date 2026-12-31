package ec.gob.sumak.engagement.domain;

/** The content breaks a structural rule. The message never carries the offending value. */
public class InvalidContentException extends RuntimeException {
  public InvalidContentException(String message) {
    super(message);
  }
}
