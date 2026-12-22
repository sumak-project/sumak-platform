package ec.gob.sumak.incident.application.port;

import ec.gob.sumak.messaging.JdbcInbox;
import java.util.UUID;

/** Consumer deduplication, in the transaction of the event effect. */
public interface EventInbox {
  JdbcInbox.Registration register(UUID eventId, String eventType, String payloadDigest);
}
