package ec.gob.sumak.media.application;

/** The resource kind, content type or size is not allowed. The message is fixed text. */
public class UploadNotAllowedException extends RuntimeException {
  public UploadNotAllowedException() {
    super("upload not allowed for this resource kind, type or size");
  }
}
