package ec.gob.sumak.ballot.application.port;

import java.util.Optional;
import java.util.UUID;

/** Deduplication of write commands; the caller decides what a digest mismatch means. */
public interface IdempotencyStore {
  Optional<IdempotencyEntry> find(String scopeKey, String operation, UUID commandId);

  /** Registers the entry; false when the key already exists. */
  boolean register(IdempotencyEntry entry);
}
