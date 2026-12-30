package ec.gob.sumak.ballot.application;

/** No snapshot is installed for the process. */
public class ProcessNotFoundException extends RuntimeException {
  public ProcessNotFoundException() {
    super("process not found");
  }
}
