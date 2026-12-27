package ec.gob.sumak.budget.application.port;

import ec.gob.sumak.budget.domain.FundsCommitment;
import java.util.Optional;
import java.util.UUID;

public interface FundsCommitments {
  Optional<FundsCommitment> findByRequest(UUID requestRef);

  /**
   * @return false when the request already has a decision; nothing is stored then
   */
  boolean insert(FundsCommitment commitment);
}
