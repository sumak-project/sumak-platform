package ec.gob.sumak.budget.application.port;

import java.util.UUID;

/** The budget classifier items a line may reference. */
public interface ClassifierCatalog {
  boolean exists(UUID classifierItemRef);
}
