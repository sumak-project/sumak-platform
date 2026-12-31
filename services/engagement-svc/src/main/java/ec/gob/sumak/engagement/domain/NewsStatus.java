package ec.gob.sumak.engagement.domain;

/**
 * Lifecycle of an article: DRAFT is private, PUBLISHED is visible to citizens, ARCHIVED is hidden.
 */
public enum NewsStatus {
  DRAFT,
  PUBLISHED,
  ARCHIVED
}
