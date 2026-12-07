package ec.gob.sumak.citizen.application;

/** A suspended profile cannot be edited by its holder. */
public final class ProfileSuspendedException extends RuntimeException {
  public ProfileSuspendedException() {
    super("profile is suspended");
  }
}
