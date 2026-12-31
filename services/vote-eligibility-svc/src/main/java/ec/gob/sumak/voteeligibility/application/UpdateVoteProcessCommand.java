package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.domain.ProcessText;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Request to replace the title, window and presentation text of a DRAFT process. */
public record UpdateVoteProcessCommand(
    UUID commandId,
    UUID processId,
    long expectedVersion,
    String title,
    Instant opensAt,
    Instant closesAt,
    ProcessText text) {
  public UpdateVoteProcessCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(processId, "processId");
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(opensAt, "opensAt");
    Objects.requireNonNull(closesAt, "closesAt");
    Objects.requireNonNull(text, "text");
    if (expectedVersion < 1) {
      throw new IllegalArgumentException("expectedVersion must be at least 1");
    }
  }
}
