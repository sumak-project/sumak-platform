package ec.gob.sumak.identity.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Evidence that a staff subject exists in the institutional directory. References are opaque; they
 * never carry a cedula, password or token. Lengths follow the owned data model.
 */
public record StaffSubjectProof(
    String staffDirectoryRef, String proofRef, String method, Instant verifiedAt) {
  public StaffSubjectProof {
    requireText(staffDirectoryRef, "staffDirectoryRef", 255);
    requireText(proofRef, "proofRef", 160);
    requireText(method, "method", 32);
    Objects.requireNonNull(verifiedAt, "verifiedAt");
  }

  private static void requireText(String value, String name, int maxLength) {
    Objects.requireNonNull(value, name);
    if (value.isBlank() || value.length() > maxLength) {
      throw new IllegalArgumentException(name + " is blank or too long");
    }
  }
}
