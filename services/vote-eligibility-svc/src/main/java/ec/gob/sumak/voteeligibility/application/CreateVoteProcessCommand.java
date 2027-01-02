package ec.gob.sumak.voteeligibility.application;

import ec.gob.sumak.voteeligibility.domain.OptionPresentation;
import ec.gob.sumak.voteeligibility.domain.ProcessText;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Request to create a vote process in DRAFT. References are opaque identifiers owned by other
 * services; they are not validated here (slice 2). {@code territoryVersionRef} and each {@code
 * parishRef} may be null.
 */
public record CreateVoteProcessCommand(
    UUID commandId,
    String title,
    Instant opensAt,
    Instant closesAt,
    UUID ruleRef,
    String protocolVersion,
    UUID territoryVersionRef,
    List<OptionDraft> options,
    ProcessText text) {

  /** Without presentation text. */
  public CreateVoteProcessCommand(
      UUID commandId,
      String title,
      Instant opensAt,
      Instant closesAt,
      UUID ruleRef,
      String protocolVersion,
      UUID territoryVersionRef,
      List<OptionDraft> options) {
    this(
        commandId,
        title,
        opensAt,
        closesAt,
        ruleRef,
        protocolVersion,
        territoryVersionRef,
        options,
        ProcessText.NONE);
  }

  /** One requested option with its presentation content and projects. */
  public record OptionDraft(
      UUID programRef,
      UUID parishRef,
      String displayLabel,
      int position,
      OptionPresentation presentation,
      List<ProjectDraft> projects) {
    public OptionDraft {
      Objects.requireNonNull(programRef, "programRef");
      Objects.requireNonNull(displayLabel, "displayLabel");
      Objects.requireNonNull(presentation, "presentation");
      projects = List.copyOf(Objects.requireNonNull(projects, "projects"));
    }

    /** An option without presentation content. */
    public OptionDraft(UUID programRef, UUID parishRef, String displayLabel) {
      this(programRef, parishRef, displayLabel, 0, OptionPresentation.NONE, List.of());
    }
  }

  /** One requested project of an option; its id is assigned by the service. */
  public record ProjectDraft(
      String name,
      String nameKi,
      java.math.BigDecimal durationValue,
      ec.gob.sumak.voteeligibility.domain.DurationUnit durationUnit,
      java.math.BigDecimal costUsd) {
    public ProjectDraft {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(durationValue, "durationValue");
      Objects.requireNonNull(durationUnit, "durationUnit");
      Objects.requireNonNull(costUsd, "costUsd");
    }
  }

  public CreateVoteProcessCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(opensAt, "opensAt");
    Objects.requireNonNull(closesAt, "closesAt");
    Objects.requireNonNull(ruleRef, "ruleRef");
    Objects.requireNonNull(protocolVersion, "protocolVersion");
    options = List.copyOf(Objects.requireNonNull(options, "options"));
    Objects.requireNonNull(text, "text");
  }
}
