package ec.gob.sumak.engagement.application;

/** No such meeting, or it is not visible to the caller. */
public class MeetingNotFoundException extends RuntimeException {
  public MeetingNotFoundException() {
    super("meeting not found");
  }
}
