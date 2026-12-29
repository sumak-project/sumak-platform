package ec.gob.sumak.voteeligibility.application.port;

import java.util.Objects;
import java.util.UUID;

/** A stored command outcome. {@code resourceRef} is the owned resource it produced, if any. */
public record IdempotencyEntry(
    String scopeKey, String operation, UUID commandId, String requestDigest, UUID resourceRef) {
  public IdempotencyEntry {
    Objects.requireNonNull(scopeKey, "scopeKey");
    Objects.requireNonNull(operation, "operation");
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(requestDigest, "requestDigest");
  }
}
