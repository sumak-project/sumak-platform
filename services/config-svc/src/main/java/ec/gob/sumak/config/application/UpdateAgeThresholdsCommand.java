package ec.gob.sumak.config.application;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A requested change of age thresholds. A null age keeps the value of the expected version.
 *
 * @param actorRef account that Identity authorized
 */
public record UpdateAgeThresholdsCommand(
    UUID commandId,
    UUID actorRef,
    Integer registrationAge,
    Integer voteAge,
    Integer incidentAge,
    Instant effectiveFrom,
    long expectedVersion) {

  public UpdateAgeThresholdsCommand {
    Objects.requireNonNull(commandId, "commandId");
    Objects.requireNonNull(actorRef, "actorRef");
    Objects.requireNonNull(effectiveFrom, "effectiveFrom");
    if (expectedVersion < 0) {
      throw new IllegalArgumentException("expectedVersion must not be negative");
    }
    if (registrationAge == null && voteAge == null && incidentAge == null) {
      throw new IllegalArgumentException("at least one age is required");
    }
  }
}
