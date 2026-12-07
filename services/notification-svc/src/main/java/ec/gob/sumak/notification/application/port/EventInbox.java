package ec.gob.sumak.notification.application.port;

import java.util.UUID;

/** Consumer deduplication (table {@code inbox_event}); stores ids and the event type only. */
public interface EventInbox {
  /** True when the event id was recorded now; false when it had been processed before. */
  boolean register(UUID eventId, String eventType);
}
