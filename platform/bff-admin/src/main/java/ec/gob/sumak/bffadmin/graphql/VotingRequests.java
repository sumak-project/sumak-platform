package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.contracts.voteeligibility.v1.AddVoteOptionRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CloseVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.CreateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.GetVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.ListVoteProcessesRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.OpenVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.OptionContent;
import ec.gob.sumak.contracts.voteeligibility.v1.ProcessContent;
import ec.gob.sumak.contracts.voteeligibility.v1.UpdateVoteOptionRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.UpdateVoteProcessRequest;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteOptionInput;
import ec.gob.sumak.contracts.voteeligibility.v1.VoteProjectInput;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Translates GraphQL arguments into vote-eligibility-svc requests. Only the shape of values is
 * checked here (UUIDs, versions, list bounds); texts, amounts, tints and the process state belong
 * to vote-eligibility-svc.
 */
final class VotingRequests {
  /** Same bound as vote-eligibility-svc. */
  static final int MAX_PROJECTS = 50;

  static final int MAX_OPTIONS = 100;
  private static final Set<String> STATUSES = Set.of("DRAFT", "OPEN", "CLOSED");

  record ProcessContentInput(String titleKi, String descriptionEs, String descriptionKi) {}

  record OptionContentInput(
      String labelKi,
      String descriptionEs,
      String descriptionKi,
      String icon,
      String tint,
      Integer audioSeconds) {}

  record ProjectInput(
      String nameEs, String nameKi, String durationValue, String durationUnit, String costUsd) {}

  record OptionInput(
      String programRef,
      String parishRef,
      String displayLabel,
      OptionContentInput content,
      Integer position,
      List<ProjectInput> projects) {}

  record CreateInput(
      String commandId,
      String title,
      Instant opensAt,
      Instant closesAt,
      String ruleRef,
      String protocolVersion,
      String territoryVersionRef,
      List<OptionInput> options,
      ProcessContentInput content) {}

  record UpdateInput(
      String commandId,
      String processId,
      int expectedVersion,
      String title,
      Instant opensAt,
      Instant closesAt,
      ProcessContentInput content) {}

  record AddOptionInput(
      String commandId, String processId, int expectedVersion, OptionInput option) {}

  record UpdateOptionInput(
      String commandId,
      String processId,
      String optionId,
      int expectedVersion,
      String parishRef,
      String displayLabel,
      boolean enabled,
      Integer position,
      OptionContentInput content,
      List<ProjectInput> projects) {}

  record CommandInput(String commandId, String processId, int expectedVersion) {}

  private VotingRequests() {}

  static ListVoteProcessesRequest list(String status) {
    if (status != null && !STATUSES.contains(status)) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return ListVoteProcessesRequest.newBuilder().setStatus(status == null ? "" : status).build();
  }

  static GetVoteProcessRequest get(String id) {
    return GetVoteProcessRequest.newBuilder().setProcessId(Wire.uuid(id)).build();
  }

  static CreateVoteProcessRequest create(CreateInput input) {
    if (input.options() == null || input.options().size() > MAX_OPTIONS) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    var request =
        CreateVoteProcessRequest.newBuilder()
            .setCommandId(Wire.uuid(input.commandId()))
            .setTitle(input.title())
            .setOpensAt(Wire.timestamp(input.opensAt()))
            .setClosesAt(Wire.timestamp(input.closesAt()))
            .setRuleRef(Wire.uuid(input.ruleRef()))
            .setProtocolVersion(input.protocolVersion())
            .setContent(processContent(input.content()));
    if (input.territoryVersionRef() != null) {
      request.setTerritoryVersionRef(Wire.uuid(input.territoryVersionRef()));
    }
    input.options().forEach(option -> request.addOptions(option(option)));
    return request.build();
  }

  static UpdateVoteProcessRequest update(UpdateInput input) {
    return UpdateVoteProcessRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setProcessId(Wire.uuid(input.processId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .setTitle(input.title())
        .setOpensAt(Wire.timestamp(input.opensAt()))
        .setClosesAt(Wire.timestamp(input.closesAt()))
        .setContent(processContent(input.content()))
        .build();
  }

  static AddVoteOptionRequest addOption(AddOptionInput input) {
    return AddVoteOptionRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setProcessId(Wire.uuid(input.processId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .setOption(option(input.option()))
        .build();
  }

  static UpdateVoteOptionRequest updateOption(UpdateOptionInput input) {
    var request =
        UpdateVoteOptionRequest.newBuilder()
            .setCommandId(Wire.uuid(input.commandId()))
            .setProcessId(Wire.uuid(input.processId()))
            .setOptionId(Wire.uuid(input.optionId()))
            .setExpectedVersion(version(input.expectedVersion()))
            .setDisplayLabel(input.displayLabel())
            .setEnabled(input.enabled())
            .setPosition(input.position() == null ? 0 : input.position())
            .setContent(optionContent(input.content()));
    if (input.parishRef() != null) {
      request.setParishRef(Wire.uuid(input.parishRef()));
    }
    projects(input.projects()).forEach(request::addProjects);
    return request.build();
  }

  static OpenVoteProcessRequest open(CommandInput input) {
    return OpenVoteProcessRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setProcessId(Wire.uuid(input.processId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .build();
  }

  static CloseVoteProcessRequest close(CommandInput input) {
    return CloseVoteProcessRequest.newBuilder()
        .setCommandId(Wire.uuid(input.commandId()))
        .setProcessId(Wire.uuid(input.processId()))
        .setExpectedVersion(version(input.expectedVersion()))
        .build();
  }

  private static VoteOptionInput option(OptionInput input) {
    var option =
        VoteOptionInput.newBuilder()
            .setProgramRef(Wire.uuid(input.programRef()))
            .setDisplayLabel(input.displayLabel())
            .setPosition(input.position() == null ? 0 : input.position())
            .setContent(optionContent(input.content()));
    if (input.parishRef() != null) {
      option.setParishRef(Wire.uuid(input.parishRef()));
    }
    projects(input.projects()).forEach(option::addProjects);
    return option.build();
  }

  private static List<VoteProjectInput> projects(List<ProjectInput> inputs) {
    if (inputs == null) {
      return List.of();
    }
    if (inputs.size() > MAX_PROJECTS) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return inputs.stream()
        .map(
            p ->
                VoteProjectInput.newBuilder()
                    .setNameEs(p.nameEs())
                    .setNameKi(orEmpty(p.nameKi()))
                    .setDurationValue(p.durationValue())
                    .setDurationUnit(p.durationUnit())
                    .setCostUsd(p.costUsd())
                    .build())
        .toList();
  }

  private static OptionContent optionContent(OptionContentInput input) {
    if (input == null) {
      return OptionContent.getDefaultInstance();
    }
    return OptionContent.newBuilder()
        .setLabelKi(orEmpty(input.labelKi()))
        .setDescriptionEs(orEmpty(input.descriptionEs()))
        .setDescriptionKi(orEmpty(input.descriptionKi()))
        .setIcon(orEmpty(input.icon()))
        .setTint(orEmpty(input.tint()))
        .setAudioSeconds(input.audioSeconds() == null ? 0 : input.audioSeconds())
        .build();
  }

  private static ProcessContent processContent(ProcessContentInput input) {
    if (input == null) {
      return ProcessContent.getDefaultInstance();
    }
    return ProcessContent.newBuilder()
        .setTitleKi(orEmpty(input.titleKi()))
        .setDescriptionEs(orEmpty(input.descriptionEs()))
        .setDescriptionKi(orEmpty(input.descriptionKi()))
        .build();
  }

  private static long version(int expected) {
    if (expected < 1) {
      throw new ApiError(ApiError.Code.VALIDATION_FAILED);
    }
    return expected;
  }

  private static String orEmpty(String value) {
    return value == null ? "" : value;
  }
}
