package ec.gob.sumak.identity.application;

/** Citizen registration data passed to the identity provider. */
public record CitizenRegistration(
    String commandId,
    String cedula,
    String firstNames,
    String lastNames,
    String email,
    String password) {
  @Override
  public String toString() {
    return "CitizenRegistration[redacted]";
  }
}
