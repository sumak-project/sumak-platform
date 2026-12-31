package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.CreateVoteProcessCommand.ProjectDraft;
import ec.gob.sumak.voteeligibility.domain.OptionPresentation;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Request to replace the editable content of an option of a DRAFT process. The projects are the
 * complete new list (an empty list removes them all); the program reference never changes.
 */
public record UpdateVoteOptionCommand(
    UUID commandId,
    UUID processId,
    UUID optionId,
    long expectedVersion,
    UUID parishRef,
    String displayLabel,
    boolean enabled,
    int position,
    OptionPresentation presentation,
    List<ProjectDraft> projects) {
  public UpdateVoteOptionCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(processId, "processId");
    Objects.requireNonNull(optionId, "optionId");
    Objects.requireNonNull(displayLabel, "displayLabel");
    Objects.requireNonNull(presentation, "presentation");
    projects = List.copyOf(Objects.requireNonNull(projects, "projects"));
    if (expectedVersion < 1) {
      throw new IllegalArgumentException("expectedVersion must be at least 1");
    }
  }
}
