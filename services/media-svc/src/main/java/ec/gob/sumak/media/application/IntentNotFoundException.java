package ec.gob.sumak.media.application;

/** No upload intent of this caller has that id. */
public class IntentNotFoundException extends RuntimeException {
  public IntentNotFoundException() {
    super("upload intent not found");
  }
}
