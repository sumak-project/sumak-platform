package ec.gob.sumak.media.application;

/** The store holds no object for the intent yet; the client may retry the confirmation. */
public class ObjectNotUploadedException extends RuntimeException {
  public ObjectNotUploadedException() {
    super("object not uploaded");
  }
}
