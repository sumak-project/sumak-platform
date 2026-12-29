package ec.gob.sumak.registry.application.port;

import ec.gob.sumak.registry.domain.RegistryRecord;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/** Persistence of registry records inside the owner database. */
public interface RegistryRecordRepository {
  void addAll(Collection<RegistryRecord> records);

  Optional<RegistryRecord> findByBatchAndDocumentHmac(UUID batchId, String documentHmac);

  /**
   * The record of the most recent ACTIVE batch that contains the document, whatever its own status
   * (a newer inactive record overrides an older active one). Empty when no active batch has it.
   */
  Optional<RegistryRecord> findLatestByDocumentHmac(String documentHmac);

  long countByBatch(UUID batchId);
}
