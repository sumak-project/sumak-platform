package ec.gob.sumak.voteeligibility.application;

import java.util.Objects;
import java.util.UUID;

/** Request to add an option (program) with its content to a DRAFT process. */
public record AddVoteOptionCommand(
    UUID commandId,
    UUID processId,
    long expectedVersion,
    CreateVoteProcessCommand.OptionDraft option) {
  public AddVoteOptionCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(processId, "processId");
    Objects.requireNonNull(option, "option");
    if (expectedVersion < 1) {
      throw new IllegalArgumentException("expectedVersion must be at least 1");
    }
  }
}
