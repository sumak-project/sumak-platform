package ec.gob.sumak.registry.application.port;

/** The key custody cannot compute the document HMAC now. The check must fail closed. */
public class HmacKeyUnavailableException extends RuntimeException {
  public HmacKeyUnavailableException() {
    super("document key custody is unavailable");
  }
}
