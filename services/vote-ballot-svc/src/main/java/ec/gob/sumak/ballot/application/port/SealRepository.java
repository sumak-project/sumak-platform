package ec.gob.sumak.ballot.application.port;

import ec.gob.sumak.ballot.domain.BallotSeal;
import java.util.Optional;
import java.util.UUID;

/** Storage of the final seal of a process. A seal is never updated or deleted. */
public interface SealRepository {
  Optional<BallotSeal> find(UUID processId);

  void add(BallotSeal seal);
}
