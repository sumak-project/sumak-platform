package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionView;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessView;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProjectView;
import java.time.Instant;
import java.util.List;

/**
 * Response types of the voting content contract, built from vote-eligibility-svc messages. An empty
 * optional text becomes {@code null}; nothing is truncated or invented. Citizens see only the
 * enabled options of a process that is not DRAFT.
 */
final class VotingViews {

  record ProcessContent(String titleKi, String descriptionEs, String descriptionKi) {}

  record OptionContent(
      String labelKi,
      String descriptionEs,
      String descriptionKi,
      String icon,
      String tint,
      int audioSeconds) {}

  record Project(
      String projectId,
      String nameEs,
      String nameKi,
      String durationValue,
      String durationUnit,
      String costUsd) {}

  record Option(
      String optionId,
      String programRef,
      String parishRef,
      String displayLabel,
      boolean enabled,
      int position,
      OptionContent content,
      List<Project> projects) {}

  record Process(
      String processId,
      String title,
      ProcessContent content,
      Instant opensAt,
      Instant closesAt,
      String status,
      int rowVersion,
      List<Option> options) {}

  record ProcessCommand(String processId, String status, int rowVersion) {}

  record OptionCommand(String processId, String optionId, String status, int rowVersion) {}

  private VotingViews() {}

  static Process process(VoteProcessView source) {
    boolean draft = "DRAFT".equals(source.getStatus());
    var content = source.getContent();
    return new Process(
        source.getProcessId(),
        source.getTitle(),
        new ProcessContent(
            blankToNull(content.getTitleKi()),
            blankToNull(content.getDescriptionEs()),
            blankToNull(content.getDescriptionKi())),
        // A missing time is not replaced by the epoch; the non-null field fails.
        source.hasOpensAt() ? Wire.instant(source.getOpensAt()) : null,
        source.hasClosesAt() ? Wire.instant(source.getClosesAt()) : null,
        source.getStatus(),
        Wire.version(source.getRowVersion()),
        source.getOptionsList().stream()
            .filter(option -> draft || option.getEnabled())
            .map(VotingViews::option)
            .toList());
  }

  private static Option option(VoteOptionView source) {
    var content = source.getContent();
    return new Option(
        source.getOptionId(),
        source.getProgramRef(),
        blankToNull(source.getParishRef()),
        source.getDisplayLabel(),
        source.getEnabled(),
        source.getPosition(),
        new OptionContent(
            blankToNull(content.getLabelKi()),
            blankToNull(content.getDescriptionEs()),
            blankToNull(content.getDescriptionKi()),
            blankToNull(content.getIcon()),
            blankToNull(content.getTint()),
            content.getAudioSeconds()),
        source.getProjectsList().stream().map(VotingViews::project).toList());
  }

  private static Project project(VoteProjectView source) {
    return new Project(
        source.getProjectId(),
        source.getNameEs(),
        blankToNull(source.getNameKi()),
        source.getDurationValue(),
        source.getDurationUnit(),
        source.getCostUsd());
  }

  static ProcessCommand command(VoteProcessCommandResponse source) {
    return new ProcessCommand(
        source.getProcessId(), source.getStatus(), Wire.version(source.getRowVersion()));
  }

  static ProcessCommand command(OpenVoteProcessResponse source) {
    return new ProcessCommand(
        source.getProcessId(), source.getStatus(), Wire.version(source.getRowVersion()));
  }

  static ProcessCommand created(
      ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessResponse source) {
    return new ProcessCommand(
        source.getProcessId(), source.getStatus(), Wire.version(source.getRowVersion()));
  }

  static OptionCommand command(VoteOptionCommandResponse source) {
    return new OptionCommand(
        source.getProcessId(),
        source.getOptionId(),
        source.getStatus(),
        Wire.version(source.getRowVersion()));
  }

  private static String blankToNull(String value) {
    return value.isEmpty() ? null : value;
  }
}
