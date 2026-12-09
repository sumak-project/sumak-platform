package ec.gob.sumak.identity.application.port;

/** The OIDC identity or directory subject already belongs to an account. */
public final class IdentityAlreadyLinkedException extends IllegalStateException {
  private static final long serialVersionUID = 1L;

  public IdentityAlreadyLinkedException() {
    super("identity is already linked");
  }
}
