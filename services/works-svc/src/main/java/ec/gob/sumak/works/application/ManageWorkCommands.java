package ec.gob.sumak.works.application;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Commands of {@link ManageWorkService}; every command carries its idempotency key. */
public final class ManageWorkCommands {
  private ManageWorkCommands() {}

  public record Create(UUID commandId, WorkSpec spec) {
    public Create {
      Objects.requireNonNull(commandId, "commandId");
      Objects.requireNonNull(spec, "spec");
    }
  }

  public record Update(UUID commandId, UUID workRef, long expectedVersion, WorkSpec spec) {
    public Update {
      Objects.requireNonNull(commandId, "commandId");
      Objects.requireNonNull(workRef, "workRef");
      Objects.requireNonNull(spec, "spec");
      if (expectedVersion < 1) {
        throw new IllegalArgumentException("expected_version must be positive");
      }
    }
  }

  public record Progress(
      UUID commandId,
      UUID workRef,
      long expectedVersion,
      BigDecimal physicalProgress,
      BigDecimal financialProgress,
      int phase) {
    public Progress {
      Objects.requireNonNull(commandId, "commandId");
      Objects.requireNonNull(workRef, "workRef");
      Objects.requireNonNull(physicalProgress, "physicalProgress");
      Objects.requireNonNull(financialProgress, "financialProgress");
      if (expectedVersion < 1) {
        throw new IllegalArgumentException("expected_version must be positive");
      }
    }
  }
}
