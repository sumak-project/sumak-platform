package ec.gob.sumak.registry.application.port;

import ec.gob.sumak.registry.domain.RegistryRecord;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/** Persistence of registry records inside the owner database. */
public interface RegistryRecordRepository {
  void addAll(Collection<RegistryRecord> records);

  Optional<RegistryRecord> findByBatchAndDocumentHmac(UUID batchId, String documentHmac);

  long countByBatch(UUID batchId);
}
