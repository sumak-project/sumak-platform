package ec.gob.sumak.engagement.domain;

/** The meeting is in a state that does not allow the requested change. */
public class MeetingStateException extends RuntimeException {
  /** Why the change was refused; the name is the stable reason code suffix. */
  public enum Reason {
    NOT_EDITABLE,
    NOT_PUBLISHABLE,
    ACTA_NOT_PUBLISHABLE
  }

  private final Reason reason;

  public MeetingStateException(String message, Reason reason) {
    super(message);
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}
