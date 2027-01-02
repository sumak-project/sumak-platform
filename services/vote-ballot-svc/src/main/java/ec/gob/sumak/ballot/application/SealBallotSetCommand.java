package ec.gob.sumak.ballot.application;

import java.util.Objects;
import java.util.UUID;

/** Request to seal the ballot set of a process. {@code commandId} is the idempotency key. */
public record SealBallotSetCommand(UUID commandId, UUID processId, String snapshotHash) {
  public SealBallotSetCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(processId, "processId");
    Objects.requireNonNull(snapshotHash, "snapshotHash");
  }
}
