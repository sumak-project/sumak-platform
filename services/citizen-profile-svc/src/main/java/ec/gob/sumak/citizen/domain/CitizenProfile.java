package ec.gob.sumak.citizen.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Citizen profile keyed by the opaque account reference. It holds no cedula and no contact data.
 * The aggregate is immutable: a transition returns the next state; persistence applies it with the
 * optimistic {@code rowVersion}.
 */
public record CitizenProfile(
    UUID id,
    UUID accountRef,
    ProfileStatus status,
    String language,
    long identityVersion,
    Instant createdAt,
    Instant updatedAt,
    long rowVersion) {

  public static final String DEFAULT_LANGUAGE = "es";

  public CitizenProfile {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(accountRef, "accountRef");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(language, "language");
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
    if (identityVersion < 1) {
      throw new IllegalArgumentException("identityVersion must be >= 1");
    }
    if (rowVersion < 1) {
      throw new IllegalArgumentException("rowVersion must be >= 1");
    }
  }

  /** First profile of an account, created from its first IdentityLinked event. */
  public static CitizenProfile register(
      UUID id, UUID accountRef, ProfileStatus status, long identityVersion, Instant now) {
    return new CitizenProfile(
        id, accountRef, status, DEFAULT_LANGUAGE, identityVersion, now, now, 1);
  }

  /** The only version this account accepts next: strictly the successor of the watermark. */
  public long expectedNextIdentityVersion() {
    return identityVersion + 1;
  }

  /**
   * Applies a later IdentityLinked event. A status that moves backwards (ACTIVE to PENDING) is
   * refused: the dictionary allows PENDING to ACTIVE to SUSPENDED only; staying put is allowed.
   */
  public CitizenProfile applyIdentityVersion(ProfileStatus next, long version, Instant now) {
    if (version != expectedNextIdentityVersion()) {
      throw new IllegalArgumentException("version is not the successor of the watermark");
    }
    if (next.ordinal() < status.ordinal()) {
      throw new IllegalStateException("status cannot move backwards");
    }
    return new CitizenProfile(
        id, accountRef, next, language, version, createdAt, now, rowVersion + 1);
  }
}
