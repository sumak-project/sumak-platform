package ec.gob.sumak.budget.application.port;

import ec.gob.sumak.budget.domain.FundingSource;
import java.util.Optional;
import java.util.UUID;

public interface FundingSources {
  Optional<FundingSource> findSource(UUID id);

  /**
   * @return false when the code already exists in the fiscal year
   */
  boolean insert(FundingSource source);
}
