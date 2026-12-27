package ec.gob.sumak.works.domain;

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
    UUID incidentRef) {
  public Work {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(parishRef, "parishRef");
    Objects.requireNonNull(status, "status");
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
        incident);
  }

  /** A voucher can only be registered once the work was published. */
  public void requirePublished() {
    if (publishedAt == null) {
      throw new WorkNotPublishedException();
    }
  }
}
