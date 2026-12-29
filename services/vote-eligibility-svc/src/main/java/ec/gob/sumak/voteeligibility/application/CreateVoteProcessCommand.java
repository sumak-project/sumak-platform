package ec.gob.sumak.voteeligibility.application;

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
    List<OptionDraft> options) {

  /** One requested option. */
  public record OptionDraft(UUID programRef, UUID parishRef, String displayLabel) {
    public OptionDraft {
      Objects.requireNonNull(programRef, "programRef");
      Objects.requireNonNull(displayLabel, "displayLabel");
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
  }
}
