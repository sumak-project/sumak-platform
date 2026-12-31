package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.port.VoteEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * Process-level facts of the administration slice: {@code VoteProcessClosed} and {@code
 * VoteProcessContentChanged}. The payload carries only the process reference and version; the
 * content itself is read through the query RPCs. No voter, credential or location data.
 */
final class VoteProcessChangedEvent {
  static final String CLOSED = "VoteProcessClosed";
  static final String CONTENT_CHANGED = "VoteProcessContentChanged";
  static final String AGGREGATE = "VoteProcess";
  static final int SCHEMA_VERSION = 1;

  private VoteProcessChangedEvent() {}

  static VoteEvent of(String type, UUID eventId, UUID processRef, long version, Instant at) {
    var payload =
        "{\"eventId\":\"%s\",\"occurredAt\":\"%s\",\"aggregateId\":\"%s\",\"aggregateVersion\":%d,\"processRef\":\"%s\",\"version\":%d}"
            .formatted(eventId, at, processRef, version, processRef, version);
    return new VoteEvent(
        eventId, AGGREGATE, processRef, version, type, SCHEMA_VERSION, payload, at);
  }
}
