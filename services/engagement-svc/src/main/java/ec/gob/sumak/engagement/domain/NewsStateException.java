package ec.gob.sumak.engagement.domain;

/** The article is in a status that does not allow the requested change. */
public class NewsStateException extends RuntimeException {
  private final boolean editable;

  public NewsStateException(String message, boolean editable) {
    super(message);
    this.editable = editable;
  }

  /**
   * False when the article cannot be edited at all (ARCHIVED); true when only publishing failed.
   */
  public boolean editable() {
    return editable;
  }
}
