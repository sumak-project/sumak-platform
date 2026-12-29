package ec.gob.sumak.budget.application.port;

import java.util.Optional;
import java.util.UUID;

/** Idempotency records of write commands, scoped by the acting account and the operation. */
public interface CommandLog {
  /** The stored outcome of a completed command. */
  record Entry(String requestDigest, UUID resourceRef, long version, long sequence) {}

  Optional<Entry> find(UUID actorRef, String operation, UUID commandId);

  /**
   * @return false when the command was recorded meanwhile by a concurrent transaction
   */
  boolean record(UUID actorRef, String operation, UUID commandId, Entry entry);
}
