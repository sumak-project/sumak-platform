package ec.gob.sumak.voteeligibility.application.port;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** What the urna needs to install a process: process-level data only, never a voter identifier. */
public record BallotInstallRequest(
    UUID commandId,
    UUID processRef,
    EligibilitySnapshot snapshot,
    List<Option> options,
    Instant opensAt,
    Instant closesAt,
    String protocolVersion,
    String ruleVersion) {

  /** One ballot option; {@code territoryRef} is null when the option is not territorial. */
  public record Option(UUID optionRef, UUID territoryRef) {
    public Option {
      Objects.requireNonNull(optionRef, "optionRef");
    }
  }

  public BallotInstallRequest {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(processRef, "processRef");
    Objects.requireNonNull(snapshot, "snapshot");
    options = List.copyOf(Objects.requireNonNull(options, "options"));
    Objects.requireNonNull(opensAt, "opensAt");
    Objects.requireNonNull(closesAt, "closesAt");
    Objects.requireNonNull(protocolVersion, "protocolVersion");
    Objects.requireNonNull(ruleVersion, "ruleVersion");
  }
}
