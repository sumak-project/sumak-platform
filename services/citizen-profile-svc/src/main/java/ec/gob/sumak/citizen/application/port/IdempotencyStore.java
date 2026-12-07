package ec.gob.sumak.citizen.application.port;

import java.util.Optional;
import java.util.UUID;

/**
 * Idempotency records of write commands (ADR-0010). Call it inside the unit of work of the command
 * so the record commits together with the effect.
 */
public interface IdempotencyStore {

  /** A previously completed command: its request digest and the result it produced. */
  record Entry(String requestDigest, UUID resourceRef, long resultVersion, boolean changed) {}

  Optional<Entry> find(UUID commandId, UUID accountRef, String operation);

  /** Records the result; the profile row lock held by the caller serializes duplicates. */
  void register(
      UUID commandId,
      UUID accountRef,
      String operation,
      String requestDigest,
      UUID resourceRef,
      long resultVersion,
      boolean changed);
}
