package ec.gob.sumak.voteeligibility.application;

import java.util.Objects;
import java.util.UUID;

/** Request to open a DRAFT process, with the row version the caller last read. */
public record OpenVoteProcessCommand(UUID commandId, UUID processId, long expectedVersion) {
  public OpenVoteProcessCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(processId, "processId");
    if (expectedVersion < 1) {
      throw new IllegalArgumentException("expectedVersion must be at least 1");
    }
  }
}
