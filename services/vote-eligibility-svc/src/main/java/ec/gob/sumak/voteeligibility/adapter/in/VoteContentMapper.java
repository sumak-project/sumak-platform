package ec.gob.sumak.voteeligibility.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.voteeligibility.v1.OptionContent;
import ec.gob.sumak.contracts.voteeligibility.v1.ProcessContent;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionView;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessCommandResponse;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProcessView;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProjectInput;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProjectView;
import ec.gob.sumak.voteeligibility.application.CreateVoteProcessCommand.ProjectDraft;
import ec.gob.sumak.voteeligibility.application.VoteOptionReceipt;
import ec.gob.sumak.voteeligibility.application.VoteProcessReceipt;
import ec.gob.sumak.voteeligibility.domain.DurationUnit;
import ec.gob.sumak.voteeligibility.domain.OptionPresentation;
import ec.gob.sumak.voteeligibility.domain.ProcessText;
import ec.gob.sumak.voteeligibility.domain.ProgramTint;
import ec.gob.sumak.voteeligibility.domain.VoteOption;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import ec.gob.sumak.voteeligibility.domain.VoteProject;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Maps the content messages of the gRPC contract to and from the domain. Empty strings mean "not
 * set"; malformed numbers, units and tints are {@code IllegalArgumentException} ({@code
 * INVALID_ARGUMENT}). No value is logged.
 */
final class VoteContentMapper {
  private VoteContentMapper() {}

  static ProcessText text(ProcessContent content) {
    return new ProcessText(
        blankToNull(content.getTitleKi()),
        blankToNull(content.getDescriptionEs()),
        blankToNull(content.getDescriptionKi()));
  }

  static OptionPresentation presentation(OptionContent content) {
    var tint = content.getTint();
    return new OptionPresentation(
        blankToNull(content.getLabelKi()),
        blankToNull(content.getDescriptionEs()),
        blankToNull(content.getDescriptionKi()),
        blankToNull(content.getIcon()),
        tint.isEmpty() ? null : ProgramTint.valueOf(tint),
        content.getAudioSeconds() == 0 ? null : content.getAudioSeconds());
  }

  static List<ProjectDraft> projects(List<VoteProjectInput> inputs) {
    return inputs.stream()
        .map(
            p ->
                new ProjectDraft(
                    p.getNameEs(),
                    blankToNull(p.getNameKi()),
                    decimal(p.getDurationValue()),
                    DurationUnit.valueOf(p.getDurationUnit()),
                    decimal(p.getCostUsd())))
        .toList();
  }

  static VoteProcessView view(VoteProcess p) {
    var view =
        VoteProcessView.newBuilder()
            .setProcessId(p.id().toString())
            .setTitle(p.title())
            .setContent(
                ProcessContent.newBuilder()
                    .setTitleKi(nullToBlank(p.text().titleKi()))
                    .setDescriptionEs(nullToBlank(p.text().descriptionEs()))
                    .setDescriptionKi(nullToBlank(p.text().descriptionKi())))
            .setOpensAt(timestamp(p.opensAt()))
            .setClosesAt(timestamp(p.closesAt()))
            .setStatus(p.status().name())
            .setRowVersion(p.rowVersion());
    p.options().forEach(o -> view.addOptions(option(o)));
    return view.build();
  }

  private static VoteOptionView option(VoteOption o) {
    var pr = o.presentation();
    var view =
        VoteOptionView.newBuilder()
            .setOptionId(o.id().toString())
            .setProgramRef(o.programRef().toString())
            .setParishRef(o.parishRef().map(Object::toString).orElse(""))
            .setDisplayLabel(o.displayLabel())
            .setEnabled(o.enabled())
            .setPosition(o.position())
            .setContent(
                OptionContent.newBuilder()
                    .setLabelKi(nullToBlank(pr.labelKi()))
                    .setDescriptionEs(nullToBlank(pr.descriptionEs()))
                    .setDescriptionKi(nullToBlank(pr.descriptionKi()))
                    .setIcon(nullToBlank(pr.icon()))
                    .setTint(pr.tint() == null ? "" : pr.tint().name())
                    .setAudioSeconds(pr.audioSeconds() == null ? 0 : pr.audioSeconds()));
    o.projects().forEach(project -> view.addProjects(project(project)));
    return view.build();
  }

  private static VoteProjectView project(VoteProject p) {
    return VoteProjectView.newBuilder()
        .setProjectId(p.id().toString())
        .setNameEs(p.name())
        .setNameKi(p.nameKi().orElse(""))
        .setDurationValue(p.durationValue().toPlainString())
        .setDurationUnit(p.durationUnit().name())
        .setCostUsd(p.costUsd().toPlainString())
        .build();
  }

  static VoteProcessCommandResponse response(VoteProcessReceipt receipt) {
    return VoteProcessCommandResponse.newBuilder()
        .setProcessId(receipt.processId().toString())
        .setStatus(receipt.status().name())
        .setRowVersion(receipt.rowVersion())
        .build();
  }

  static VoteOptionCommandResponse response(VoteOptionReceipt receipt) {
    return VoteOptionCommandResponse.newBuilder()
        .setProcessId(receipt.processId().toString())
        .setOptionId(receipt.optionId().toString())
        .setStatus(receipt.status().name())
        .setRowVersion(receipt.rowVersion())
        .build();
  }

  private static Timestamp timestamp(Instant instant) {
    return Timestamp.newBuilder()
        .setSeconds(instant.getEpochSecond())
        .setNanos(instant.getNano())
        .build();
  }

  private static BigDecimal decimal(String value) {
    try {
      return new BigDecimal(value);
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException("not a decimal number", invalid);
    }
  }

  private static String blankToNull(String value) {
    return value.isEmpty() ? null : value;
  }

  private static String nullToBlank(String value) {
    return value == null ? "" : value;
  }
}
