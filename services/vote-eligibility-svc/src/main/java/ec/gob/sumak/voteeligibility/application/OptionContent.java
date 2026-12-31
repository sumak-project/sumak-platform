package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.application.CreateVoteProcessCommand.ProjectDraft;
import ec.gob.sumak.voteeligibility.domain.VoteProject;
import java.util.List;
import java.util.UUID;

/** Builds the domain projects of an option from the requested drafts; ids are assigned here. */
final class OptionContent {
  private OptionContent() {}

  static List<VoteProject> projects(List<ProjectDraft> drafts) {
    return drafts.stream()
        .map(
            d ->
                new VoteProject(
                    UUID.randomUUID(),
                    d.name(),
                    d.nameKi(),
                    d.durationValue(),
                    d.durationUnit(),
                    d.costUsd()))
        .toList();
  }
}
