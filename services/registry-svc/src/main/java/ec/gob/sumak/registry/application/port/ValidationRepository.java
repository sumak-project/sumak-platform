package ec.gob.sumak.registry.application.port;

import ec.gob.sumak.registry.domain.RegistryValidation;
import java.util.Optional;
import java.util.UUID;

/** Append-only persistence of eligibility results inside the owner database. */
public interface ValidationRepository {
  void add(RegistryValidation validation);

  Optional<RegistryValidation> findById(UUID id);
}
