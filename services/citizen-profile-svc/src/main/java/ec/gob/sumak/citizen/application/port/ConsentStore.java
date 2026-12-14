package ec.gob.sumak.citizen.application.port;

import ec.gob.sumak.citizen.domain.ConsentDecision;
import java.util.Optional;
import java.util.UUID;

/** Persistence of the append-only consent history. Call it inside the command's unit of work. */
public interface ConsentStore {

  /** Latest decision of the citizen for the purpose, if any. */
  Optional<ConsentDecision> latest(UUID citizenId, String purpose);

  /** Appends a decision; history is never updated or deleted. */
  void append(ConsentDecision decision);
}
