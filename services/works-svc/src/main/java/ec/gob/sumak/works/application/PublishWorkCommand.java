package ec.gob.sumak.works.application;

import java.util.Objects;
import java.util.UUID;

/** {@code incidentRef} is optional (null). */
public record PublishWorkCommand(
    UUID workRef, long expectedVersion, UUID commandId, UUID incidentRef) {
  public PublishWorkCommand {
    Objects.requireNonNull(workRef, "workRef");
    Objects.requireNonNull(commandId, "commandId");
    if (expectedVersion < 1) {
      throw new IllegalArgumentException("expected_version must be positive");
    }
  }
}
