package ec.gob.sumak.voteeligibility.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One alternative of a vote process: a budget program, optionally tied to a parish, with the
 * presentation content administrators enter (SCRUM-438) and its participatory projects. The
 * references are stored unvalidated (validation against budget and geo is a later slice).
 * Immutable.
 */
public final class VoteOption {
  static final int MAX_LABEL = 200;
  static final int MAX_PROJECTS = 50;

  private final UUID id;
  private final UUID programRef;
  private final UUID parishRef;
  private final String displayLabel;
  private final boolean enabled;
  private final int position;
  private final OptionPresentation presentation;
  private final List<VoteProject> projects;
  private final Instant createdAt;
  private final Instant updatedAt;

  @SuppressWarnings("java:S107") // one parameter per stored column
  private VoteOption(
      UUID id,
      UUID programRef,
      UUID parishRef,
      String displayLabel,
      boolean enabled,
      int position,
      OptionPresentation presentation,
      List<VoteProject> projects,
      Instant createdAt,
      Instant updatedAt) {
    this.id = Objects.requireNonNull(id, "id");
    this.programRef = Objects.requireNonNull(programRef, "programRef");
    this.parishRef = parishRef;
    this.displayLabel = Checks.text(displayLabel, "displayLabel", MAX_LABEL);
    this.enabled = enabled;
    if (position < 0) {
      throw new InvalidVoteProcessException("position must not be negative");
    }
    this.position = position;
    this.presentation = Objects.requireNonNull(presentation, "presentation");
    var copy = List.copyOf(Objects.requireNonNull(projects, "projects"));
    if (copy.size() > MAX_PROJECTS) {
      throw new InvalidVoteProcessException("an option has at most " + MAX_PROJECTS + " projects");
    }
    if (copy.stream().map(VoteProject::id).distinct().count() != copy.size()) {
      throw new InvalidVoteProcessException("project ids must be unique");
    }
    this.projects = copy;
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
  }

  /** A new, enabled option without presentation. {@code parishRef} may be null. */
  public static VoteOption create(
      UUID id, UUID programRef, UUID parishRef, String displayLabel, Instant now) {
    return new VoteOption(
        id,
        programRef,
        parishRef,
        displayLabel,
        true,
        0,
        OptionPresentation.NONE,
        List.of(),
        now,
        now);
  }

  /** A new, enabled option with its presentation content and projects. */
  @SuppressWarnings("java:S107") // the creation command carries these fields
  public static VoteOption create(
      UUID id,
      UUID programRef,
      UUID parishRef,
      String displayLabel,
      int position,
      OptionPresentation presentation,
      List<VoteProject> projects,
      Instant now) {
    return new VoteOption(
        id, programRef, parishRef, displayLabel, true, position, presentation, projects, now, now);
  }

  public static VoteOption restore(
      UUID id,
      UUID programRef,
      UUID parishRef,
      String displayLabel,
      boolean enabled,
      Instant createdAt,
      Instant updatedAt) {
    return new VoteOption(
        id,
        programRef,
        parishRef,
        displayLabel,
        enabled,
        0,
        OptionPresentation.NONE,
        List.of(),
        createdAt,
        updatedAt);
  }

  @SuppressWarnings("java:S107") // one parameter per stored column
  public static VoteOption restore(
      UUID id,
      UUID programRef,
      UUID parishRef,
      String displayLabel,
      boolean enabled,
      int position,
      OptionPresentation presentation,
      List<VoteProject> projects,
      Instant createdAt,
      Instant updatedAt) {
    return new VoteOption(
        id,
        programRef,
        parishRef,
        displayLabel,
        enabled,
        position,
        presentation,
        projects,
        createdAt,
        updatedAt);
  }

  public VoteOption disabled(Instant now) {
    return new VoteOption(
        id,
        programRef,
        parishRef,
        displayLabel,
        false,
        position,
        presentation,
        projects,
        createdAt,
        now);
  }

  /** The same option with new editable content; the program reference never changes. */
  @SuppressWarnings("java:S107") // the update command carries these fields
  public VoteOption revised(
      UUID newParishRef,
      String newLabel,
      boolean newEnabled,
      int newPosition,
      OptionPresentation newPresentation,
      List<VoteProject> newProjects,
      Instant now) {
    return new VoteOption(
        id,
        programRef,
        newParishRef,
        newLabel,
        newEnabled,
        newPosition,
        newPresentation,
        newProjects,
        createdAt,
        now);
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

  public int position() {
    return position;
  }

  public OptionPresentation presentation() {
    return presentation;
  }

  public List<VoteProject> projects() {
    return projects;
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
