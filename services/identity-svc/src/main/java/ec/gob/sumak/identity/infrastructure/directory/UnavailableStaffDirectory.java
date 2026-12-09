package ec.gob.sumak.identity.infrastructure.directory;

import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.util.Optional;

/** Fails closed: no institutional directory integration is approved yet. */
public final class UnavailableStaffDirectory implements StaffDirectory {
  @Override
  public Optional<StaffSubjectProof> verify(OidcIdentity identity) {
    return Optional.empty();
  }
}
