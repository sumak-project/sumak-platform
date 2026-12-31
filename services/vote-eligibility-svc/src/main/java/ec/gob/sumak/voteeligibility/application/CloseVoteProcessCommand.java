package ec.gob.sumak.voteeligibility.application;

import java.util.Objects;
import java.util.UUID;

/** Request to close an OPEN process, with the row version the caller last read. */
public record CloseVoteProcessCommand(UUID commandId, UUID processId, long expectedVersion) {
  public CloseVoteProcessCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(processId, "processId");
    if (expectedVersion < 1) {
      throw new IllegalArgumentException("expectedVersion must be at least 1");
    }
  }
}
