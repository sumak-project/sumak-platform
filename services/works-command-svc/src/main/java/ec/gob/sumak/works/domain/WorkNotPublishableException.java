package ec.gob.sumak.works.domain;

/** Only a draft work can be published by this slice. */
public class WorkNotPublishableException extends RuntimeException {
  public WorkNotPublishableException() {
    super("work is not a draft");
  }
}
