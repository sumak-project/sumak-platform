package ec.gob.sumak.identity.application.port;

/** The directory did not prove the subject; the message carries no subject data. */
public final class StaffSubjectNotProvisionedException extends IllegalStateException {
  private static final long serialVersionUID = 1L;

  public StaffSubjectNotProvisionedException() {
    super("staff subject is not provisioned");
  }
}
