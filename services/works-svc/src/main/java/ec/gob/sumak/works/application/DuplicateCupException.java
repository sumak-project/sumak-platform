package ec.gob.sumak.works.application;

public class DuplicateCupException extends RuntimeException {
  public DuplicateCupException() {
    super("cup already in use");
  }
}
