package ec.gob.sumak.citizen.application;

/** No profile for the account reference. The message never echoes the reference. */
public final class ProfileNotFoundException extends RuntimeException {
  public ProfileNotFoundException() {
    super("profile not found");
  }
}
