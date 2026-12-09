package ec.gob.sumak.identity.application.port;

import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Keyset read of staff accounts, ordered by the unsigned (database) order of the account id. */
public interface InstitutionalUserDirectory {
  /**
   * Null {@code status}, {@code role} or {@code afterAccountId} means no restriction. The role
   * filter matches assignments in force at {@code now}.
   */
  List<IdentityAccount> findStaff(
      AccountStatus status, InstitutionalRole role, Instant now, UUID afterAccountId, int limit);
}
