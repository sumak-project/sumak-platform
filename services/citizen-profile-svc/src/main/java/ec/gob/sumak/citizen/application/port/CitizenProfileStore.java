package ec.gob.sumak.citizen.application.port;

import ec.gob.sumak.citizen.domain.CitizenProfile;
import java.util.Optional;
import java.util.UUID;

/** Persistence of the profile aggregate. */
public interface CitizenProfileStore {

  /** Reads the profile; inside a transaction it locks the row until commit. */
  Optional<CitizenProfile> lockByAccountRef(UUID accountRef);

  Optional<CitizenProfile> findByAccountRef(UUID accountRef);

  void insert(CitizenProfile profile);

  /** Updates guarded by the previous row version; throws when another writer won. */
  void update(CitizenProfile next, long expectedRowVersion);
}
