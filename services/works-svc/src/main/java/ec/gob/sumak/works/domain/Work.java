package ec.gob.sumak.works.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The part of a work this slice reads and publishes. {@code publishedAt} and {@code incidentRef}
 * are null until set; {@code version} is the optimistic row version.
 */
public record Work(
    UUID id,
    String title,
    UUID parishRef,
    WorkStatus status,
    Instant publishedAt,
    long publicationVersion,
    long version,
    UUID incidentRef,
    WorkProfile profile) {
  public Work {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(parishRef, "parishRef");
    Objects.requireNonNull(status, "status");
  }

  /** Work without tracking attributes (publication slice and tests). */
  public Work(
      UUID id,
      String title,
      UUID parishRef,
      WorkStatus status,
      Instant publishedAt,
      long publicationVersion,
      long version,
      UUID incidentRef) {
    this(id, title, parishRef, status, publishedAt, publicationVersion, version, incidentRef, null);
  }

  /** A new draft at row version 1. */
  public static Work create(
      UUID id, String title, String titleKi, UUID parishRef, WorkProfile profile) {
    Objects.requireNonNull(profile, "profile");
    requireTitle(title);
    return new Work(
        id, title, parishRef, WorkStatus.DRAFT, null, 0, 1, null, profile.withTitleKi(titleKi));
  }

  /** Replaces the editable content; publication state is kept. */
  public Work update(String newTitle, String newTitleKi, UUID newParish, WorkProfile newProfile) {
    requireTitle(newTitle);
    Objects.requireNonNull(newProfile, "profile");
    return new Work(
        id,
        newTitle,
        Objects.requireNonNull(newParish, "parishRef"),
        status,
        publishedAt,
        publicationVersion,
        version + 1,
        incidentRef,
        carryProgress(newProfile).withTitleKi(newTitleKi));
  }

  /** Progress is changed only through {@link #updateProgress}; an update keeps it. */
  private WorkProfile carryProgress(WorkProfile edited) {
    return profile == null
        ? edited
        : edited.withProgress(
            profile.physicalProgress(), profile.financialProgress(), profile.phase());
  }

  /**
   * Records progress of a published work. Status follows it: 100 percent physical completes the
   * work (and needs the delivery phase); any progress starts a planned one.
   */
  public Work updateProgress(BigDecimal physical, BigDecimal financial, int phase) {
    requirePublished();
    if (profile == null) {
      throw new IllegalStateException("work has no tracking profile");
    }
    var next = profile.withProgress(physical, financial, phase);
    var complete = physical.compareTo(BigDecimal.valueOf(100)) == 0;
    if (complete && phase != 2) {
      throw new IllegalArgumentException("a completed work must be in the delivery phase");
    }
    var nextStatus = status;
    if (status != WorkStatus.SUSPENDED) {
      nextStatus =
          complete ? WorkStatus.COMPLETED : physical.signum() > 0 ? WorkStatus.IN_PROGRESS : status;
    }
    return new Work(
        id,
        title,
        parishRef,
        nextStatus,
        publishedAt,
        publicationVersion,
        version + 1,
        incidentRef,
        next);
  }

  private static void requireTitle(String value) {
    if (value == null || value.isBlank() || value.length() > 240) {
      throw new IllegalArgumentException("title must be 1..240 characters");
    }
  }

  /** Publishes a draft work; {@code incident} is the optional motivating incident. */
  public Work publish(UUID incident, Instant now) {
    if (status != WorkStatus.DRAFT) {
      throw new WorkNotPublishableException();
    }
    return new Work(
        id,
        title,
        parishRef,
        WorkStatus.PLANNED,
        Objects.requireNonNull(now, "now"),
        publicationVersion + 1,
        version + 1,
        incident,
        profile);
  }

  /** A voucher can only be registered once the work was published. */
  public void requirePublished() {
    if (publishedAt == null) {
      throw new WorkNotPublishedException();
    }
  }
}
