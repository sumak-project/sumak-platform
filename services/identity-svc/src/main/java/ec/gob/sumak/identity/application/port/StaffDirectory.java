package ec.gob.sumak.identity.application.port;

import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.util.Optional;

/** Read-only view of the institutional directory (RF-AUTH-18). It never creates users. */
public interface StaffDirectory {
  /** Proof for an already provisioned staff subject; empty when it cannot be proven. */
  Optional<StaffSubjectProof> verify(OidcIdentity identity);
}
