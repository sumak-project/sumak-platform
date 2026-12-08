package ec.gob.sumak.notification.application.port;

import java.util.UUID;

/**
 * Consumer deduplication (table {@code inbox_event}); stores ids, the event type and a payload
 * digest only.
 */
public interface EventInbox {
  /** What recording an event id found. */
  enum Registration {
    /** First time: recorded now. */
    RECORDED,
    /** Seen before with the same digest (or recorded before digests existed): no effect. */
    DUPLICATE,
    /** Seen before with another digest: the id is being reused with other content. */
    DIGEST_MISMATCH
  }

  /**
   * Records the event id with the SHA-256 hex digest of its content, or tells how it matches the
   * recorded one. Never changes a recorded row.
   */
  Registration register(UUID eventId, String eventType, String payloadDigest);
}
