package ec.gob.sumak.media.application.port;

import java.util.Optional;
import java.util.UUID;

/** Idempotency records of write commands, scoped by the acting account and the operation. */
public interface CommandLog {
  /** The stored outcome: the intent the command touched and an optional outcome code. */
  record Entry(String requestDigest, UUID intentRef, String resultCode) {}

  Optional<Entry> find(UUID actorRef, String operation, UUID commandId);

  /**
   * @return false when the command was recorded meanwhile by a concurrent transaction
   */
  boolean record(UUID actorRef, String operation, UUID commandId, Entry entry);
}
