package ec.gob.sumak.works.application;

public class WorkNotFoundException extends RuntimeException {
  public WorkNotFoundException() {
    super("work not found");
  }
}
