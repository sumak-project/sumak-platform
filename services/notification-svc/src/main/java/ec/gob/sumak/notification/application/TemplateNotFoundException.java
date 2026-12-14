package ec.gob.sumak.notification.application;

/** No active template exists for the requested code. */
public final class TemplateNotFoundException extends RuntimeException {
  public TemplateNotFoundException() {
    super("template not found");
  }
}
