package ec.gob.sumak.ballot.domain;

import java.util.Objects;
import java.util.UUID;

/** One votable option of a process; {@code territoryRef} is optional. */
public record BallotOptionSnapshot(UUID optionRef, UUID territoryRef) {
  public BallotOptionSnapshot {
    Objects.requireNonNull(optionRef, "optionRef");
  }
}
