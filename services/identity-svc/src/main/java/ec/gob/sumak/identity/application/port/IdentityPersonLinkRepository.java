package ec.gob.sumak.identity.application.port;

import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.util.Optional;
import java.util.UUID;

public interface IdentityPersonLinkRepository {
  boolean existsByStaffDirectoryRef(String staffDirectoryRef);

  Optional<UUID> findAccountIdByStaffDirectoryRef(String staffDirectoryRef);

  void addStaffLink(UUID accountId, StaffSubjectProof proof);
}
