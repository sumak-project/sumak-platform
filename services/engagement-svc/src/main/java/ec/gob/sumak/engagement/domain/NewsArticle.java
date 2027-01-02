package ec.gob.sumak.engagement.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * News article aggregate. Immutable: every change returns a new instance with the next row version.
 * DRAFT can be edited, published or archived; PUBLISHED can be edited or archived; ARCHIVED is
 * final.
 */
public final class NewsArticle {
  private final UUID id;
  private final NewsContent content;
  private final NewsStatus status;
  private final Instant publishedAt;
  private final Instant createdAt;
  private final Instant updatedAt;
  private final long rowVersion;

  private NewsArticle(
      UUID id,
      NewsContent content,
      NewsStatus status,
      Instant publishedAt,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion) {
    this.id = Objects.requireNonNull(id, "id");
    this.content = Objects.requireNonNull(content, "content");
    this.status = Objects.requireNonNull(status, "status");
    this.publishedAt = publishedAt;
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
    this.rowVersion = rowVersion;
  }

  public static NewsArticle draft(UUID id, NewsContent content, Instant now) {
    return new NewsArticle(id, content, NewsStatus.DRAFT, null, now, now, 1);
  }

  /** Rebuilds a stored article. */
  public static NewsArticle restore(
      UUID id,
      NewsContent content,
      NewsStatus status,
      Instant publishedAt,
      Instant createdAt,
      Instant updatedAt,
      long rowVersion) {
    return new NewsArticle(id, content, status, publishedAt, createdAt, updatedAt, rowVersion);
  }

  public NewsArticle revise(NewsContent newContent, Instant now) {
    requireEditable();
    return next(newContent, status, publishedAt, now);
  }

  public NewsArticle publish(Instant now) {
    requireEditable();
    if (status != NewsStatus.DRAFT) {
      throw new NewsStateException("only a draft can be published", true);
    }
    if (content.blocks().isEmpty()) {
      throw new NewsStateException("an article without blocks cannot be published", true);
    }
    return next(content, NewsStatus.PUBLISHED, now, now);
  }

  public NewsArticle archive(Instant now) {
    requireEditable();
    return next(content, NewsStatus.ARCHIVED, publishedAt, now);
  }

  private void requireEditable() {
    if (status == NewsStatus.ARCHIVED) {
      throw new NewsStateException("an archived article cannot change", false);
    }
  }

  private NewsArticle next(NewsContent c, NewsStatus s, Instant published, Instant now) {
    return new NewsArticle(id, c, s, published, createdAt, now, rowVersion + 1);
  }

  public UUID id() {
    return id;
  }

  public NewsContent content() {
    return content;
  }

  public NewsStatus status() {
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

  public long rowVersion() {
    return rowVersion;
  }
}
