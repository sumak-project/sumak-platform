package ec.gob.sumak.notification.application.port;

import java.util.Optional;
import java.util.UUID;

/** Command deduplication (table {@code idempotency_record}); never stores responses or secrets. */
public interface IdempotencyStore {

  record Record(String requestDigest, UUID resourceRef) {}

  Optional<Record> find(String scopeKey, String operation, UUID commandId);

  /** False when the key exists already (concurrent command), in which case the caller re-reads. */
  boolean register(
      String scopeKey, String operation, UUID commandId, String requestDigest, UUID resourceRef);
}
