package ec.gob.sumak.votetally.application.port;

import ec.gob.sumak.votetally.domain.TallyRun;
import java.util.Optional;
import java.util.UUID;

/** Persistence of tally runs, owned by this service. */
public interface TallyRunRepository {
  Optional<TallyRun> findById(UUID id);

  Optional<TallyRun> findByNaturalKey(UUID processRef, int sealVersion, String algorithmVersion);

  /** Stores the run; false when the natural key already exists (nothing is stored). */
  boolean add(TallyRun run);
}
