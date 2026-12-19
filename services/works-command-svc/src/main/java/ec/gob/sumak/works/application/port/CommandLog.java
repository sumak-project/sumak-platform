package ec.gob.sumak.works.application.port;

import java.util.Optional;
import java.util.UUID;

/** Idempotency records of write commands, scoped by the acting account. */
public interface CommandLog {
  /** The stored outcome of a completed command. */
  record Entry(String requestDigest, UUID workRef, long publicationVersion, long version) {}

  Optional<Entry> find(UUID actorRef, UUID commandId);

  /**
   * @return false when the command was recorded meanwhile by a concurrent transaction
   */
  boolean record(UUID actorRef, UUID commandId, Entry entry);
}
