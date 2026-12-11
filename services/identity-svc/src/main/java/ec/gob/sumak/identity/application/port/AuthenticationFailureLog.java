package ec.gob.sumak.identity.application.port;

/** Records rejected authentication without identifiers. */
public interface AuthenticationFailureLog {
  void record(AuthenticationFailedException.Reason reason);
}
