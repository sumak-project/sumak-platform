package ec.gob.sumak.engagement.application;

/** No such article (or not visible to the caller of a published read). */
public class NewsNotFoundException extends RuntimeException {
  public NewsNotFoundException() {
    super("news article not found");
  }
}
