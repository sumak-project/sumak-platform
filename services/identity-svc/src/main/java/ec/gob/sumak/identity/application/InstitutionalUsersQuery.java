package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.util.Objects;
import java.util.UUID;

/** Optional filters are null; {@code cursor} is the opaque value returned by a previous page. */
public record InstitutionalUsersQuery(
    UUID actorAccountId, AccountStatus status, InstitutionalRole role, String cursor, int first) {

  public static final int MAX_PAGE_SIZE = 100;

  public InstitutionalUsersQuery {
    Objects.requireNonNull(actorAccountId, "actorAccountId");
    if (first < 1 || first > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("first must be between 1 and " + MAX_PAGE_SIZE);
    }
  }
}
