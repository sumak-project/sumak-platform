package ec.gob.sumak.engagement.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Meeting aggregate with its optional minutes (acta). Immutable: every change returns a new
 * instance with the next row version. DRAFT can be edited, published or cancelled; PUBLISHED can be
 * edited or cancelled; CANCELLED is final. The acta can be set on a non-cancelled meeting and is
 * shown to citizens only after {@link #publishActa}. The attendance count is maintained by the
 * attendance store and never changes the row version.
 */
public final class Meeting {
  private final UUID id;
  private final MeetingContent content;
  private final MeetingActa acta;
  private final Instant actaPublishedAt;
  private final MeetingStatus status;
  private final Instant publishedAt;
  private final Instant createdAt;
  private final Instant updatedAt;
  private final int attendanceCount;
  private final long rowVersion;

  private Meeting(
      UUID id,
      MeetingContent content,
      MeetingActa acta,
      Instant actaPublishedAt,
      MeetingStatus status,
      Instant publishedAt,
      Instant createdAt,
      Instant updatedAt,
      int attendanceCount,
      long rowVersion) {
    this.id = Objects.requireNonNull(id, "id");
    this.content = Objects.requireNonNull(content, "content");
    this.acta = acta;
    this.actaPublishedAt = actaPublishedAt;
    this.status = Objects.requireNonNull(status, "status");
    this.publishedAt = publishedAt;
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    this.attendanceCount = attendanceCount;
    this.rowVersion = rowVersion;
  }

  public static Meeting draft(UUID id, MeetingContent content, Instant now) {
    return new Meeting(id, content, null, null, MeetingStatus.DRAFT, null, now, now, 0, 1);
  }

  /** Rebuilds a stored meeting. */
  public static Meeting restore(
      UUID id,
      MeetingContent content,
      MeetingActa acta,
      Instant actaPublishedAt,
      MeetingStatus status,
      Instant publishedAt,
      Instant createdAt,
      Instant updatedAt,
      int attendanceCount,
      long rowVersion) {
    return new Meeting(
        id,
        content,
        acta,
        actaPublishedAt,
        status,
        publishedAt,
        createdAt,
        updatedAt,
        attendanceCount,
        rowVersion);
  }

  public Meeting revise(MeetingContent newContent, Instant now) {
    requireEditable();
    return next(newContent, acta, actaPublishedAt, status, publishedAt, now);
  }

  public Meeting publish(Instant now) {
    requireEditable();
    if (status != MeetingStatus.DRAFT) {
      throw new MeetingStateException(
          "only a draft can be published", MeetingStateException.Reason.NOT_PUBLISHABLE);
    }
    return next(content, acta, actaPublishedAt, MeetingStatus.PUBLISHED, now, now);
  }

  public Meeting cancel(Instant now) {
    requireEditable();
    return next(content, acta, actaPublishedAt, MeetingStatus.CANCELLED, publishedAt, now);
  }

  public Meeting withActa(MeetingActa newActa, Instant now) {
    requireEditable();
    Objects.requireNonNull(newActa, "acta");
    return next(content, newActa, actaPublishedAt, status, publishedAt, now);
  }

  public Meeting publishActa(Instant now) {
    requireEditable();
    if (status != MeetingStatus.PUBLISHED || acta == null || actaPublishedAt != null) {
      throw new MeetingStateException(
          "the acta needs a published meeting and an unpublished acta",
          MeetingStateException.Reason.ACTA_NOT_PUBLISHABLE);
    }
    return next(content, acta, now, status, publishedAt, now);
  }

  /** The meeting as citizens may see it: the acta is dropped until it is published. */
  public Meeting forCitizens() {
    if (actaPublishedAt != null || acta == null) {
      return this;
    }
    return new Meeting(
        id,
        content,
        null,
        null,
        status,
        publishedAt,
        createdAt,
        updatedAt,
        attendanceCount,
        rowVersion);
  }

  private void requireEditable() {
    if (status == MeetingStatus.CANCELLED) {
      throw new MeetingStateException(
          "a cancelled meeting cannot change", MeetingStateException.Reason.NOT_EDITABLE);
    }
  }

  private Meeting next(
      MeetingContent c,
      MeetingActa a,
      Instant actaPublished,
      MeetingStatus s,
      Instant published,
      Instant now) {
    return new Meeting(
        id, c, a, actaPublished, s, published, createdAt, now, attendanceCount, rowVersion + 1);
  }

  public UUID id() {
    return id;
  }

  public MeetingContent content() {
    return content;
  }

  public Optional<MeetingActa> acta() {
    return Optional.ofNullable(acta);
  }

  public Optional<Instant> actaPublishedAt() {
    return Optional.ofNullable(actaPublishedAt);
  }

  public MeetingStatus status() {
    return status;
  }

  public Optional<Instant> publishedAt() {
    return Optional.ofNullable(publishedAt);
  }

  public Instant createdAt() {
    return createdAt;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  public int attendanceCount() {
    return attendanceCount;
  }

  public long rowVersion() {
    return rowVersion;
  }
}
