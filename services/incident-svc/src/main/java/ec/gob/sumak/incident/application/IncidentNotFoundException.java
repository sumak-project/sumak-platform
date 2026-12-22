package ec.gob.sumak.incident.application;

/** incident not found. */
public class IncidentNotFoundException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public IncidentNotFoundException() {
    super("incident not found");
  }
}
