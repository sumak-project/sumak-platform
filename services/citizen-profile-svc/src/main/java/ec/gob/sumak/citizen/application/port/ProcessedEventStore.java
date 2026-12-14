package ec.gob.sumak.citizen.application.port;

import java.util.Optional;
import java.util.UUID;

/** Inbox of processed events (docs/11_Contratos/01, "Por cada evento"). */
public interface ProcessedEventStore {

  /** The digest recorded for the event id, if it was processed. */
  Optional<String> digestOf(UUID eventId);

  /**
   * Records the event; false when the id exists already (concurrent delivery), in which case the
   * caller re-reads the digest.
   */
  boolean register(
      UUID eventId, String eventType, String digest, UUID accountRef, long aggregateVersion);
}
