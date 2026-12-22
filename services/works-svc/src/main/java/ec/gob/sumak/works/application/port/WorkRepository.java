package ec.gob.sumak.works.application.port;

import ec.gob.sumak.works.domain.Work;
import java.util.Optional;
import java.util.UUID;

public interface WorkRepository {
  /** Reads the work and locks its row until the transaction ends. */
  Optional<Work> lock(UUID workRef);

  /** Stores the publication and appends the status history of the same transition. */
  void savePublication(Work previous, Work published, UUID actorRef);
}
