package ec.gob.sumak.voteeligibility.application.port;

import java.util.Optional;
import java.util.UUID;

/**
 * Deduplication of write commands. Same key and digest returns the stored outcome; same key with
 * another digest is a conflict decided by the caller.
 */
public interface IdempotencyStore {
  Optional<IdempotencyEntry> find(String scopeKey, String operation, UUID commandId);

  /** Registers the entry; false when the key already exists. */
  boolean register(IdempotencyEntry entry);
}
