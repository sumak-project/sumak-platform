package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.EngagementEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * Facts about an article: {@code NewsPublished}, {@code NewsArchived} and {@code
 * NewsContentChanged}. The payload carries the article reference and version only; the content is
 * read through the query RPCs. No personal data.
 */
final class NewsChangedEvent {
  static final String PUBLISHED = "NewsPublished";
  static final String ARCHIVED = "NewsArchived";
  static final String CONTENT_CHANGED = "NewsContentChanged";
  static final String AGGREGATE = "NewsArticle";
  static final int SCHEMA_VERSION = 1;

  private NewsChangedEvent() {}

  static EngagementEvent of(String type, UUID eventId, UUID newsRef, long version, Instant at) {
    var payload =
        "{\"eventId\":\"%s\",\"occurredAt\":\"%s\",\"aggregateId\":\"%s\",\"aggregateVersion\":%d,\"newsRef\":\"%s\",\"version\":%d}"
            .formatted(eventId, at, newsRef, version, newsRef, version);
    return new EngagementEvent(
        eventId, AGGREGATE, newsRef, version, type, SCHEMA_VERSION, payload, at);
  }
}
