package ec.gob.sumak.voteeligibility.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One alternative of a vote process: a budget program, optionally tied to a parish. The references
 * are stored unvalidated in slice 1 (validation against budget and geo is the next slice).
 * Immutable.
 */
public final class VoteOption {
  static final int MAX_LABEL = 200;

  private final UUID id;
  private final UUID programRef;
  private final UUID parishRef;
  private final String displayLabel;
  private final boolean enabled;
  private final Instant createdAt;
  private final Instant updatedAt;

  private VoteOption(
      UUID id,
      UUID programRef,
      UUID parishRef,
      String displayLabel,
      boolean enabled,
      Instant createdAt,
      Instant updatedAt) {
    this.id = Objects.requireNonNull(id, "id");
    this.programRef = Objects.requireNonNull(programRef, "programRef");
    this.parishRef = parishRef;
    this.displayLabel = Checks.text(displayLabel, "displayLabel", MAX_LABEL);
    this.enabled = enabled;
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
  }

  /** A new, enabled option. {@code parishRef} may be null (not territorial). */
  public static VoteOption create(
      UUID id, UUID programRef, UUID parishRef, String displayLabel, Instant now) {
    return new VoteOption(id, programRef, parishRef, displayLabel, true, now, now);
  }

  public static VoteOption restore(
      UUID id,
      UUID programRef,
      UUID parishRef,
      String displayLabel,
      boolean enabled,
      Instant createdAt,
      Instant updatedAt) {
    return new VoteOption(id, programRef, parishRef, displayLabel, enabled, createdAt, updatedAt);
  }

  public VoteOption disabled(Instant now) {
    return new VoteOption(id, programRef, parishRef, displayLabel, false, createdAt, now);
  }

  public UUID id() {
    return id;
  }

  public UUID programRef() {
    return programRef;
  }

  public Optional<UUID> parishRef() {
    return Optional.ofNullable(parishRef);
  }

  public String displayLabel() {
    return displayLabel;
  }

  public boolean enabled() {
    return enabled;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  @Override
  public String toString() {
    return "VoteOption[id=" + id + ", enabled=" + enabled + "]";
  }
}
