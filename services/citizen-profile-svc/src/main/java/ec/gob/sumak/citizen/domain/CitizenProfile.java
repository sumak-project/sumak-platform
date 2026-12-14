package ec.gob.sumak.citizen.domain;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
    UUID parishRef,
    long identityVersion,
    Instant createdAt,
    Instant updatedAt,
    long rowVersion) {

  public static final String DEFAULT_LANGUAGE = "es";

  /** Supported languages (RF-CIT-03): Spanish, English and Kichwa. */
  public static final Set<String> LANGUAGES = Set.of("es", "en", "qu");

  /** Profile without a parish yet (every profile created from IdentityLinked). */
  public CitizenProfile(
      UUID id,
      UUID accountRef,
      ProfileStatus status,
      String language,
      long identityVersion,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion) {
    this(id, accountRef, status, language, null, identityVersion, createdAt, updatedAt, rowVersion);
  }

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
        id, accountRef, status, DEFAULT_LANGUAGE, null, identityVersion, now, now, 1);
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
        id, accountRef, next, language, parishRef, version, createdAt, now, rowVersion + 1);
  }

  /** Same profile with a new row version: a change of its dependent history (consent). */
  public CitizenProfile advanced(Instant now) {
    return new CitizenProfile(
        id,
        accountRef,
        status,
        language,
        parishRef,
        identityVersion,
        createdAt,
        now,
        rowVersion + 1);
  }

  /** Result of {@link #changeDetails}: the next state and the codes of the fields that changed. */
  public record DetailsChange(CitizenProfile profile, List<String> changedFieldCodes) {
    public boolean changed() {
      return !changedFieldCodes.isEmpty();
    }
  }

  /**
   * Holder edit of the non-sensitive fields. A null argument leaves the field as is; a value equal
   * to the current one is not a change. Nothing changes (and the row version stays) when no field
   * differs. A suspended profile cannot be edited and an unsupported language is refused.
   */
  public DetailsChange changeDetails(UUID newParishRef, String newLanguage, Instant now) {
    if (status == ProfileStatus.SUSPENDED) {
      throw new IllegalStateException("suspended profile cannot be edited");
    }
    if (newLanguage != null && !LANGUAGES.contains(newLanguage)) {
      throw new IllegalArgumentException("language is not supported");
    }
    var changed = new LinkedHashSet<String>();
    UUID nextParish = parishRef;
    String nextLanguage = language;
    if (newParishRef != null && !newParishRef.equals(parishRef)) {
      nextParish = newParishRef;
      changed.add("parishRef");
    }
    if (newLanguage != null && !newLanguage.equals(language)) {
      nextLanguage = newLanguage;
      changed.add("language");
    }
    if (changed.isEmpty()) {
      return new DetailsChange(this, List.of());
    }
    var next =
        new CitizenProfile(
            id,
            accountRef,
            status,
            nextLanguage,
            nextParish,
            identityVersion,
            createdAt,
            now,
            rowVersion + 1);
    return new DetailsChange(next, List.copyOf(changed));
  }
}
