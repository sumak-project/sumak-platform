package ec.gob.sumak.citizen.domain;

/** Lifecycle of a citizen profile: PENDING, then ACTIVE, then SUSPENDED (dictionary rule). */
public enum ProfileStatus {
  PENDING,
  ACTIVE,
  SUSPENDED;

  /** Same value set as the {@code AccountStatus} of the IdentityLinked contract. */
  public static ProfileStatus fromContract(String value) {
    try {
      return valueOf(value);
    } catch (IllegalArgumentException | NullPointerException unknown) {
      throw new IllegalArgumentException("unknown account status");
    }
  }
}
