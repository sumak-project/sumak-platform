package ec.gob.sumak.identity.application.port;

public final class AuthorizationDeniedException extends RuntimeException {
  public AuthorizationDeniedException(String message) {
    super(message);
  }
}
