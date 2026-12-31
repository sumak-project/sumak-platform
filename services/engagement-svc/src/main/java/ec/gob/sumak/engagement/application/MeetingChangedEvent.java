package ec.gob.sumak.engagement.application;

import ec.gob.sumak.engagement.application.port.EngagementEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * Facts about a meeting: {@code MeetingPublished}, {@code MeetingCancelled}, {@code
 * MeetingContentChanged}, {@code MeetingActaChanged} and {@code MeetingActaPublished}. The payload
 * carries the meeting reference and version only; content is read through the query RPCs. No
 * personal data.
 */
final class MeetingChangedEvent {
  static final String PUBLISHED = "MeetingPublished";
  static final String CANCELLED = "MeetingCancelled";
  static final String CONTENT_CHANGED = "MeetingContentChanged";
  static final String ACTA_CHANGED = "MeetingActaChanged";
  static final String ACTA_PUBLISHED = "MeetingActaPublished";
  static final String AGGREGATE = "Meeting";
  static final int SCHEMA_VERSION = 1;

  private MeetingChangedEvent() {}

  static EngagementEvent of(String type, UUID eventId, UUID meetingRef, long version, Instant at) {
    var payload =
        "{\"eventId\":\"%s\",\"occurredAt\":\"%s\",\"aggregateId\":\"%s\",\"aggregateVersion\":%d,\"meetingRef\":\"%s\",\"version\":%d}"
            .formatted(eventId, at, meetingRef, version, meetingRef, version);
    return new EngagementEvent(
        eventId, AGGREGATE, meetingRef, version, type, SCHEMA_VERSION, payload, at);
  }
}
