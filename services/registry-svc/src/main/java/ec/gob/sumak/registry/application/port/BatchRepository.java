package ec.gob.sumak.registry.application.port;

import ec.gob.sumak.registry.domain.RegistryImportBatch;
import java.util.Optional;
import java.util.UUID;

/** Persistence of import batches. Updates are conditional on {@code rowVersion}. */
public interface BatchRepository {
  Optional<RegistryImportBatch> findById(UUID id);

  Optional<RegistryImportBatch> findBySourceAndKey(String sourceSystem, String externalKey);

  void add(RegistryImportBatch batch);

  /** Stores the batch if the stored version is {@code batch.rowVersion() - 1}; else throws. */
  void update(RegistryImportBatch batch);
}
