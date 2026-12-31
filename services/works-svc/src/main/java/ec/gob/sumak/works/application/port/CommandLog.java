package ec.gob.sumak.works.application.port;

import java.util.Optional;
import java.util.UUID;

/** Idempotency records of write commands, scoped by the acting account. */
public interface CommandLog {
  /** The stored outcome of a completed command. */
  record Entry(String requestDigest, UUID workRef, long publicationVersion, long version) {}

  /** Publication commands keep their original operation name. */
  default Optional<Entry> find(UUID actorRef, UUID commandId) {
    return find(actorRef, "PublishWork", commandId);
  }

  Optional<Entry> find(UUID actorRef, String operation, UUID commandId);

  /**
   * @return false when the command was recorded meanwhile by a concurrent transaction
   */
  default boolean record(UUID actorRef, UUID commandId, Entry entry) {
    return record(actorRef, "PublishWork", commandId, entry);
  }

  boolean record(UUID actorRef, String operation, UUID commandId, Entry entry);
}
