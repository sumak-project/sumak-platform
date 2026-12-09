package ec.gob.sumak.identity.application.port;

/**
 * The provider did not confirm the end of the sessions. A local change made before the call stays
 * committed; repeating the command with the same command id retries only the termination. The cause
 * is dropped on purpose because it can quote identifiers or credentials.
 */
public final class ProviderSessionTerminationException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public ProviderSessionTerminationException() {
    super("identity provider did not confirm session termination");
  }
}
