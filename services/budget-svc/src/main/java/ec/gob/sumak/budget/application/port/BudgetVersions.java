package ec.gob.sumak.budget.application.port;

import ec.gob.sumak.budget.domain.BudgetVersion;
import java.util.Optional;
import java.util.UUID;

public interface BudgetVersions {
  /** Reads the version and locks its row until the transaction ends. */
  Optional<BudgetVersion> lockVersion(UUID id);

  /** The next version number of the fiscal year; the caller holds the year lock. */
  int nextNumber(UUID fiscalYearId);

  void insert(BudgetVersion version);

  /** Stores the publication and the approving account of a version locked in this transaction. */
  void savePublication(BudgetVersion published, UUID actorRef);
}
