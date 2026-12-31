package ec.gob.sumak.engagement.domain;

/**
 * Lifecycle of a meeting: DRAFT is private, PUBLISHED is visible to citizens, CANCELLED is final.
 */
public enum MeetingStatus {
  DRAFT,
  PUBLISHED,
  CANCELLED
}
