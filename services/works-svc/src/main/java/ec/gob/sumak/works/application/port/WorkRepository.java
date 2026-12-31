package ec.gob.sumak.works.application.port;

import ec.gob.sumak.works.domain.Work;
import java.util.Optional;
import java.util.UUID;

public interface WorkRepository {
  /** Reads the work and locks its row until the transaction ends. */
  Optional<Work> lock(UUID workRef);

  /** Stores the publication and appends the status history of the same transition. */
  void savePublication(Work previous, Work published, UUID actorRef);

  /** Stores a new draft and its first status-history row. */
  void insert(Work draft, UUID actorRef);

  /**
   * Stores an edit or progress change; a status history row is appended only when the status
   * changed.
   */
  void saveChange(Work previous, Work changed, UUID actorRef, String reason);

  /** Whether another work (not {@code exceptWorkRef}, may be null) already uses the CUP. */
  boolean cupInUse(String cup, UUID exceptWorkRef);
}
